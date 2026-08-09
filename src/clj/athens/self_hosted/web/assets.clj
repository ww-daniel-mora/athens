(ns athens.self-hosted.web.assets
  "Upload/storage/serving for user-attached files (images, PDFs, etc).
  See the approved plan (FILE_UPLOAD_DEFERRED_WORK.md) for the full design
  rationale - summary: binary bytes never touch Fluree (event_log.clj's own
  comment documents its 2-10MB event-size ceiling, and there's no chunking),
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
    [athens.common-db                      :as common-db]
    [athens.common-events                  :as common-events]
    [athens.common-events.graph.atomic     :as atomic-graph-ops]
    [athens.self-hosted.auth               :as auth]
    [athens.self-hosted.web.datascript     :as web.datascript]
    [clojure.java.io                       :as io]
    [clojure.string                        :as str]
    [cognitect.aws.client.api              :as aws]
    [cognitect.aws.credentials             :as aws.credentials]
    [compojure.core                        :as c]
    [datascript.core                       :as d]
    [ring.middleware.multipart-params      :as multipart-params])
  (:import
    (java.io File)
    (java.net URI)
    (java.nio.file Files)
    (java.security MessageDigest)))


;; AssetStore protocol - the one seam upload/serve depend on, never a
;; concrete backend directly (mirrors this codebase's own GraphApi
;; protocol precedent, self_hosted/graph_api.clj).

(defprotocol AssetStore
  (store! [this bytes]
    "Writes bytes (a byte[]) if not already present (content-addressed -
    a no-op if this exact content is already stored). Returns the hex
    SHA-256 hash, the AssetStore's own key for these bytes.")
  (fetch [this hash]
    "Returns {:stream <InputStream> :size <long>} for a previously stored
    hash, or nil if absent. `hash` must already be validated by the
    caller (see valid-hash?) before this is ever called with client input.")
  (exists? [this hash]
    "True if a blob with this hash is already stored. Same `hash`-must-
    already-be-validated contract as fetch."))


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


(defrecord DiskAssetStore [base-path]
  AssetStore

  (store! [_ bs]
    (let [hash (sha256-hex bs)
          f    (io/file (blob-path base-path hash))]
      (when-not (.exists f)
        (io/make-parents f)
        (with-open [out (io/output-stream f)]
          (.write out ^bytes bs)))
      hash))

  (fetch [_ hash]
    (let [f (io/file (blob-path base-path hash))]
      (when (.exists f)
        {:stream (io/input-stream f) :size (.length f)})))

  (exists? [_ hash]
    (.exists (io/file (blob-path base-path hash)))))


;; S3-compatible backend (opt-in) - any endpoint speaking the S3 API:
;; Garage, SeaweedFS, real AWS S3. Uses :endpoint-override to point at a
;; non-AWS target - see FILE_UPLOAD_DEFERRED_WORK.md for the research
;; confirming this against Garage-style endpoints.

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
  [client bucket hash]
  (not (s3-anomaly? (aws/invoke client {:op :HeadObject :request {:Bucket bucket :Key hash}}))))


(defrecord S3AssetStore [client bucket]
  AssetStore

  (store! [_ bs]
    (let [hash (sha256-hex bs)]
      (when-not (s3-object-exists? client bucket hash)
        (let [resp (aws/invoke client {:op      :PutObject
                                       :request {:Bucket bucket :Key hash :Body (io/input-stream bs)}})]
          (when (s3-anomaly? resp)
            (throw (ex-info "S3 asset upload failed" resp)))))
      hash))

  (fetch [_ hash]
    (let [resp (aws/invoke client {:op :GetObject :request {:Bucket bucket :Key hash}})]
      (when-not (s3-anomaly? resp)
        {:stream (:Body resp) :size (:ContentLength resp)})))

  (exists? [_ hash]
    (s3-object-exists? client bucket hash)))


(defn make-store
  "Constructs the configured AssetStore once, at boot - see
  components/web.clj, which threads the single instance into both this
  namespace's routes and graph-api's :asset/create existence guard.
  Defaults to :disk (zero extra services) - matches this project's
  existing docker-compose topology and is the right default for the
  common case; :s3 is opt-in, see helm/athens for the Garage subchart."
  [{:keys [backend disk s3] :as _assets-config}]
  (case (keyword (or backend :disk))
    :disk (->DiskAssetStore (:base-path disk "/srv/athens/assets/"))
    :s3   (->S3AssetStore (make-s3-client s3) (:bucket s3))))


;; Upload/serve routes

(def default-max-upload-bytes
  "25MB. No Fluree-imposed ceiling applies to the file itself (only the
  small :asset/create metadata event does) - this is purely a sane
  default against casual disk/bucket exhaustion on a single self-hosted
  instance with no quota system yet (see FILE_UPLOAD_DEFERRED_WORK.md),
  configurable via :assets {:max-upload-bytes ...}."
  (* 25 1024 1024))


(defn- wrap-require-user
  [handler secure-store]
  (fn [request]
    (if-let [user (auth/active-session-user secure-store (:session request))]
      (handler (assoc request :active-user user))
      {:status 401 :body {:error "Login required."}})))


(defn- wrap-max-upload-size
  "Rejects (413) before wrap-multipart-params ever parses the body or
  writes a tempfile, whenever the client declares its size upfront via
  Content-Length. Not sufficient alone (a chunked-encoding request has no
  Content-Length) - upload-handler re-checks the actual parsed tempfile
  size too, see there."
  [handler max-bytes]
  (fn [request]
    (let [declared (some-> (get-in request [:headers "content-length"]) parse-long)]
      (if (and declared (> declared max-bytes))
        {:status 413 :body {:error (str "File too large - max " max-bytes " bytes.")}}
        (handler request)))))


(defn- read-all-bytes
  ^bytes [^File f]
  (Files/readAllBytes (.toPath f)))


;; Magic-bytes content-type detection - never the client-declared
;; Content-Type or filename extension, both trivially spoofable. A small,
;; dependency-free allowlist rather than a heavier dependency (e.g. Tika)
;; or java.nio.file.Files/probeContentType (unreliable on minimal JRE
;; container images - see FILE_UPLOAD_DEFERRED_WORK.md).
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


(defn- sanitize-filename
  "Display-only, never used to build a storage path (the AssetStore is
  content-addressed by hash), but still lands in a Content-Disposition
  response header on the way back out - stripped of quote/control
  characters so a crafted filename can't inject header syntax."
  [filename]
  (if (str/blank? filename)
    "unnamed"
    (str/replace filename #"[\"\r\n\\]" "_")))


(defn- upload-handler
  [datascript fluree config asset-store max-bytes {:keys [active-user params]}]
  (let [{:strs [file]}            params
        {:keys [tempfile filename size]} file]
    (cond
      (nil? tempfile)
      {:status 400 :body {:error "No file provided (expected multipart field \"file\")."}}

      (and size (> size max-bytes))
      (do (io/delete-file tempfile true)
          {:status 413 :body {:error (str "File too large - max " max-bytes " bytes.")}})

      :else
      (let [bs (read-all-bytes tempfile)]
        (io/delete-file tempfile true)
        (if-let [content-type (detect-content-type bs)]
          (let [hash     (store! asset-store bs)
                safe-name (sanitize-filename filename)
                op       (atomic-graph-ops/make-asset-create-op hash safe-name content-type (alength bs))
                evt      (-> op
                             common-events/build-atomic-event
                             (common-events/add-user-uid (:user/uid active-user)))]
            (if (web.datascript/process-event! datascript fluree config evt)
              {:status 200
               :body   {:asset/hash         hash
                        :asset/filename     safe-name
                        :asset/content-type content-type
                        :asset/size         (alength bs)}}
              {:status 400 :body {:error "Could not record upload."}}))
          {:status 415 :body {:error "Unrecognized or unsupported file type."}})))))


(defn- serve-handler
  [conn asset-store {{:keys [hash]} :params}]
  (if-not (valid-hash? hash)
    {:status 404 :body {:error "Asset not found."}}
    (let [db     @conn
          eid    (common-db/e-by-av db :asset/hash hash)
          entity (when eid (d/entity db eid))]
      (if-not entity
        {:status 404 :body {:error "Asset not found."}}
        (if-let [{:keys [stream size]} (fetch asset-store hash)]
          (let [content-type (:asset/content-type entity)
                image?       (str/starts-with? content-type "image/")]
            {:status  200
             :headers {"Content-Type"        content-type
                       "Content-Disposition" (if image?
                                                "inline"
                                                (str "attachment; filename=\"" (:asset/filename entity) "\""))
                       "Cache-Control"       "public, max-age=31536000, immutable"
                       "Content-Length"      (str size)}
             :body    stream})
          ;; Metadata exists but the blob doesn't - store misconfigured/
          ;; wiped out from under the db, not a normal 404, but the
          ;; caller-facing response is the same either way.
          {:status 404 :body {:error "Asset not found."}})))))


(defn make-routes
  "wrap-format is applied once, globally, in web.clj's make-handler - see
  web.tokens/make-routes's docstring for why a locally-wrapped route group
  here would break it for every other route group compojure/routes falls
  through to first. wrap-require-user wraps AROUND wrap-multipart-params
  deliberately - an unauthenticated request is rejected before the body
  is ever parsed or a tempfile ever written to disk."
  [datascript fluree config asset-store secure-store]
  (let [conn      (:conn datascript)
        max-bytes (or (-> config :config :assets :max-upload-bytes) default-max-upload-bytes)]
    (c/context "/api/assets" []
      (wrap-require-user
        (-> (c/routes
              (c/POST "/" request (upload-handler datascript fluree config asset-store max-bytes request))
              (c/GET "/:hash" request (serve-handler conn asset-store request)))
            (wrap-max-upload-size max-bytes)
            multipart-params/wrap-multipart-params)
        secure-store))))
