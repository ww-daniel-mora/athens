(ns athens.self-hosted.web.assets
  "Upload/storage/serving for user-attached files (images, PDFs, etc).
  Binary bytes never enter the op log, which every start may have to replay,
  so files live in a separate, pluggable AssetStore (this namespace),
  content-addressed by SHA-256 so the hash is both the lookup key and a
  free integrity/dedup check; only small metadata (hash, filename,
  content-type, size, uploader) goes through the normal event-sourced
  write pipeline as a real :asset/create op (see common-events.graph.atomic
  and common-events.resolver.atomic), the same discipline every other
  write in this codebase already follows.

  Two AssetStore implementations, selected by :assets {:backend :disk|:s3}
  in CONFIG_EDN (see make-store): DiskAssetStore (default - a local,
  hash-sharded directory, zero extra services) and S3AssetStore (opt-in -
  any S3-compatible endpoint: Garage, SeaweedFS, real AWS S3; see
  helm/athens for the optional Garage subchart). Both are content-addressed
  by construction, which closes the filename-based path-traversal question
  outright - no client-supplied filename or content-type is ever used to
  build a storage path or trusted as-is; content-type is always
  server-detected here via a magic-bytes check, never the client's
  declared Content-Type."
  (:require
    [athens.lib.encryption.core            :as encryption]
    [athens.lib.logging.core               :as log]
    [clojure.java.io                       :as io]
    [clojure.string                        :as str]
    [cognitect.aws.client.api              :as aws]
    [cognitect.aws.credentials             :as aws.credentials])
  (:import
    (java.io
      BufferedInputStream
      ByteArrayInputStream
      File
      FileOutputStream)
    (java.net
      URI)
    (java.nio.file
      CopyOption
      Files
      StandardCopyOption)
    (java.security
      MessageDigest)))


;; AssetStore protocol - the one seam upload/serve depend on, never a
;; concrete backend directly (mirrors this codebase's own GraphApi
;; protocol precedent, self_hosted/graph_api.clj).

(defprotocol AssetStore

  (store!
    [this bytes]
    "Writes bytes (a byte[]) if not already present (content-addressed -
    a no-op if this exact content is already stored). Returns the hex
    SHA-256 hash, the AssetStore's own key for these bytes.")

  (fetch
    [this hash]
    "Returns {:stream <InputStream> :size <long>} for a previously stored
    hash, or nil if absent. `hash` must already be validated by the
    caller (see valid-hash?) before this is ever called with client input.")

  (exists?
    [this hash]
    "True if a blob with this hash is already stored. Same `hash`-must-
    already-be-validated contract as fetch.")

  (delete-all!
    [this]
    "Deletes every file of this store. Throws when some may be left."))


(defn- sha256-hex
  ^String [^bytes bs]
  (->> (.digest (MessageDigest/getInstance "SHA-256") bs)
       (map #(format "%02x" %))
       (apply str)))


(def hash-pattern
  "A SHA-256 hex digest: exactly 64 lowercase hex characters. Any
  :hash route param is checked against this BEFORE it's ever used to
  build a disk path or S3 key - the one realistic path-traversal/object-
  key-injection vector against a content-addressed store, closed outright
  rather than trusted."
  #"[0-9a-f]{64}")


(defn valid-hash?
  [s]
  (boolean (and s (re-matches hash-pattern s))))


;; Disk backend (default)

(defn- blob-path
  "Two-level hash-prefix sharding (git's own object-store idiom) so a
  large graph's assets don't all land in one flat directory."
  [base-path hash]
  (str base-path (subs hash 0 2) "/" (subs hash 2 4) "/" hash))


(defn- write!
  "Writes the file in one step. `key`, 32 bytes or nil, encrypts it: its name then goes
  with its bytes, so that no other file can take its place."
  [^File file ^bytes bs key]
  (let [partial (File. (str file ".partial"))]
    (io/make-parents file)
    (with-open [out (FileOutputStream. partial)]
      (.write out ^bytes (if key (encryption/encrypt key (.getName file) bs) bs))
      ;; On the disk before the move: a power cut would leave an empty file.
      (.sync (.getFD out)))
    (Files/move (.toPath partial) (.toPath file)
                (into-array CopyOption [StandardCopyOption/ATOMIC_MOVE StandardCopyOption/REPLACE_EXISTING]))))


(defn- encrypted-file?
  [file]
  (with-open [in (io/input-stream file)]
    (encryption/encrypted? (.readNBytes in 5))))


(defn- encrypt-files!
  "Encrypts the files under base-path that are not encrypted yet."
  [base-path key]
  (let [plain (->> (file-seq (io/file base-path))
                   (filter #(and (valid-hash? (.getName ^File %)) (not (encrypted-file? %)))))]
    (run! (fn [^File file]
            (write! file (Files/readAllBytes (.toPath file)) key))
          plain)
    (when (seq plain)
      (log/info "Encrypted" (count plain) "uploaded files"))))


(defrecord DiskAssetStore
  [base-path key]

  AssetStore

  (store!
    [_ bs]
    (let [hash (sha256-hex bs)
          f    (io/file (blob-path base-path hash))]
      (when-not (.exists f)
        (write! f bs key))
      hash))


  (fetch
    [_ hash]
    (let [f (io/file (blob-path base-path hash))]
      (when (.exists f)
        (if key
          (let [bs (encryption/decrypt key hash (Files/readAllBytes (.toPath f)))]
            {:stream (ByteArrayInputStream. bs) :size (alength bs)})
          {:stream (io/input-stream f) :size (.length f)}))))


  (exists?
    [_ hash]
    (.exists (io/file (blob-path base-path hash))))


  (delete-all!
    [_]
    ;; What is in a folder comes after it, so from the end each folder is empty.
    (run! io/delete-file (reverse (filter #(.exists ^File %) (file-seq (io/file base-path)))))))


;; S3-compatible backend (opt-in) - any endpoint speaking the S3 API:
;; Garage, SeaweedFS, real AWS S3. Uses :endpoint-override to point at a
;; target other than AWS.

(defn- parse-endpoint
  [url]
  (let [u (URI. url)]
    (cond-> {:hostname (.getHost u)}
      (= (.getScheme u) "http")  (assoc :protocol :http)
      (= (.getScheme u) "https") (assoc :protocol :https)
      (pos? (.getPort u))        (assoc :port (.getPort u)))))


(defn- make-s3-client
  "access-key-id/secret-access-key fall back to ASSETS_S3_ACCESS_KEY_ID/
  ASSETS_S3_SECRET_ACCESS_KEY env vars when absent from config - the
  right place for a credential regardless of deployment target, since
  neither CONFIG_EDN (a single string env var, entirely visible via
  `kubectl describe pod`/`docker inspect`) nor the equivalent
  docker-compose environment: block would be any safer to bake a secret
  into directly. helm/athens wires its assets.s3.existingSecret to these
  same two env var names (see templates/deployment.yaml)."
  [{:keys [endpoint region access-key-id secret-access-key]}]
  (let [access-key-id     (or access-key-id (System/getenv "ASSETS_S3_ACCESS_KEY_ID"))
        secret-access-key (or secret-access-key (System/getenv "ASSETS_S3_SECRET_ACCESS_KEY"))]
    (aws/client
      (cond-> {:api :s3
               ;; Garage (and most S3-compatible targets) requires SOME
               ;; region string even though it's meaningless to them - not
               ;; a workaround, Garage's own config requires one too.
               :region (or region "garage")}
        endpoint
        (assoc :endpoint-override (parse-endpoint endpoint))

        (and access-key-id secret-access-key)
        (assoc :credentials-provider
               (aws.credentials/basic-credentials-provider
                 {:access-key-id     access-key-id
                  :secret-access-key secret-access-key}))))))


(defn- s3-anomaly?
  [resp]
  (contains? resp :cognitect.anomalies/category))


(defn- s3-object-exists?
  [client bucket object-key]
  (not (s3-anomaly? (aws/invoke client {:op :HeadObject :request {:Bucket bucket :Key object-key}}))))


(defn- s3-done!
  "The answer, or an exception when the service did not do what was asked."
  [what resp]
  (when (s3-anomaly? resp)
    (throw (ex-info (str "S3 asset " what " failed") resp)))
  resp)


(defrecord S3AssetStore
  [client bucket prefix]

  AssetStore

  (store!
    [_ bs]
    (let [hash (sha256-hex bs)]
      (when-not (s3-object-exists? client bucket (str prefix hash))
        (s3-done! "upload" (aws/invoke client {:op      :PutObject
                                               :request {:Bucket bucket :Key (str prefix hash) :Body (io/input-stream bs)}})))
      hash))


  (fetch
    [_ hash]
    (let [resp (aws/invoke client {:op :GetObject :request {:Bucket bucket :Key (str prefix hash)}})]
      (when-not (s3-anomaly? resp)
        {:stream (:Body resp) :size (:ContentLength resp)})))


  (exists?
    [_ hash]
    (s3-object-exists? client bucket (str prefix hash)))


  (delete-all!
    [_]
    ;; An answer has 1000 objects at most, and those that it had are gone the next time.
    (loop []
      (let [objects (:Contents (s3-done! "listing" (aws/invoke client {:op      :ListObjectsV2
                                                                       :request {:Bucket bucket :Prefix prefix}})))]
        (when (seq objects)
          (doseq [object objects]
            (s3-done! "deletion" (aws/invoke client {:op      :DeleteObject
                                                     :request {:Bucket bucket :Key (:Key object)}})))
          (recur))))))


(defn make-store
  "Constructs the configured AssetStore of one graph - see components/graphs.clj.
  Both web.api-v1.assets' own routes and graph-api's :asset/create existence guard
  use it. `folder` is a name for the files of this graph, so that no other graph finds
  them. It is nil for the first graph, whose files are beside those folders. Defaults to :disk (zero extra services) - matches this project's
  existing docker-compose topology and is the right default for the
  common case; :s3 is opt-in, see helm/athens for the Garage subchart.

  `encryption-key`, as in the configuration, encrypts the files on the disk, also those
  that are there already. The S3 service has its own encryption."
  [{:keys [backend disk s3] :as _assets-config} encryption-key folder]
  (case (keyword (or backend :disk))
    :disk (let [base-path (str (:base-path disk "/srv/athens/assets/") (when folder (str folder "/")))
                key       (encryption/purpose-key encryption-key "files")]
            (when key
              (encrypt-files! base-path key))
            (->DiskAssetStore base-path key))
    :s3   (->S3AssetStore (make-s3-client s3) (:bucket s3) (when folder (str folder "/")))))


;; Route-layer helpers - the actual HTTP routes (upload/serve) live in
;; web.api-v1.assets now (session or PAT Bearer, docs/adr/0003), which
;; reuses these directly rather than duplicating them.

(def default-max-upload-bytes
  "25MB. Keeps one upload from filling the disk or bucket: there are no quotas.
  Configurable via :assets {:max-upload-bytes ...}."
  (* 25 1024 1024))


;; Magic-bytes content-type detection - never the client-declared
;; Content-Type or filename extension, both trivially spoofable. A small,
;; dependency-free allowlist rather than a heavier dependency (e.g. Tika)
;; or java.nio.file.Files/probeContentType (unreliable on minimal JRE
;; container images).
(def ^:private signatures
  [[[0x89 0x50 0x4E 0x47 0x0D 0x0A 0x1A 0x0A] "image/png"]
   [[0xFF 0xD8 0xFF]                          "image/jpeg"]
   [[0x47 0x49 0x46 0x38]                     "image/gif"]
   [[0x25 0x50 0x44 0x46]                     "application/pdf"]])


(defn- unsigned-byte
  [^bytes bs i]
  (bit-and (aget bs i) 0xff))


(defn- matches-signature?
  [^bytes bs sig]
  (and (>= (alength bs) (count sig))
       (every? (fn [[i b]] (= b (unsigned-byte bs i)))
               (map-indexed vector sig))))


(defn detect-content-type
  [^bytes bs]
  (some (fn [[sig content-type]] (when (matches-signature? bs sig) content-type))
        signatures))


(defn peek-content-type
  "The type of a stored file by its first bytes, which stay readable."
  [^BufferedInputStream stream]
  (let [length (apply max (map (comp count first) signatures))]
    (.mark stream length)
    (let [bs (.readNBytes stream length)]
      (.reset stream)
      (detect-content-type bs))))


(defn sanitize-filename
  "Display-only, never used to build a storage path (the AssetStore is
  content-addressed by hash), but still lands in a Content-Disposition
  response header on the way back out - stripped of quote/control
  characters so a crafted filename can't inject header syntax. Public -
  api-v1.assets' own upload-handler reuses this exact sanitization rather
  than duplicating it."
  [filename]
  (if (str/blank? filename)
    "unnamed"
    (str/replace filename #"[\"\r\n\\]" "_")))
