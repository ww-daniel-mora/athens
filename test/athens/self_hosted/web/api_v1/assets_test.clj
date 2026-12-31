(ns athens.self-hosted.web.api-v1.assets-test
  "Mirrors web/assets_test.clj's own coverage (real multipart bodies, not
   mocked :params - wrap-multipart-params' actual parsing is exercised)
   against the new /api/v1/assets surface, plus the dual-auth dimension
   (session OR Bearer, not session-only) that didn't exist there."
  (:require
    [athens.common-db                                :as common-db]
    [athens.features.api-tokens.core :as api-tokens]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.op-log-test-helpers :as op-log-helpers]
    [athens.self-hosted.secure-store-test-helpers    :as helpers]
    [athens.self-hosted.web.api-v1                   :as api-v1]
    [athens.self-hosted.web.assets                   :as web.assets]
    [clojure.java.io                                 :as io]
    [clojure.string                                  :as str]
    [clojure.test                                     :as t :refer [deftest is testing]]
    [cognitect.aws.client.api                        :as aws]
    [datascript.core                                 :as d])
  (:import
    (java.io
      ByteArrayInputStream
      ByteArrayOutputStream)
    (java.nio.file
      Files)
    (java.nio.file.attribute
      FileAttribute)
    (java.security
      MessageDigest)))


(defn- test-store
  []
  (web.assets/make-store
    {:backend :disk
     :disk    {:base-path (str (Files/createTempDirectory "athens-test-assets" (make-array FileAttribute 0)) "/")}}
    nil
    nil))


(defn- in-memory-config
  [& {:keys [max-upload-bytes]}]
  {:config (cond-> {:in-memory? true}
             max-upload-bytes (assoc :assets {:max-upload-bytes max-upload-bytes}))})


(defn- disabled-mailer
  []
  (reify mailer/InvitationMailer
    (enabled? [_] false)

    (configured [_] nil)

    (invitation-url [_ raw-token] (str "https://athens.example.com/#/invite/" raw-token))

    (send-invitation-email! [_ _ _] (throw (ex-info "unexpected send in a disabled-mailer test" {})))))


(def ^:dynamic *secure-store* nil)


(defn- with-secure-store
  [test-fn]
  (helpers/with-store
    (fn [store]
      (binding [*secure-store* store]
        (test-fn)))))


(t/use-fixtures :each with-secure-store)


(defn- active-user!
  [uid]
  (helpers/insert-account! *secure-store*
                           {:uid uid :email (str uid "@example.com")
                            :display-name "Someone"}))


(def png-signature-bytes
  (byte-array [0x89 0x50 0x4E 0x47 0x0D 0x0A 0x1A 0x0A 1 2 3 4 5 6 7 8 9 10]))


(defn- sha256-hex
  [^bytes bs]
  (->> (.digest (MessageDigest/getInstance "SHA-256") bs)
       (map #(format "%02x" %))
       (apply str)))


(defn- multipart-body
  "Hand-builds a real multipart/form-data body (not a mocked :params map) so
  wrap-multipart-params' actual parsing is exercised, not bypassed."
  [boundary field-name filename content-type ^bytes bytes]
  (let [sb (StringBuilder.)]
    (.append sb (str "--" boundary "\r\n"))
    (.append sb (str "Content-Disposition: form-data; name=\"" field-name "\"; filename=\"" filename "\"\r\n"))
    (.append sb (str "Content-Type: " content-type "\r\n\r\n"))
    (let [head (.getBytes (.toString sb) "UTF-8")
          tail (.getBytes (str "\r\n--" boundary "--\r\n") "UTF-8")
          out  (ByteArrayOutputStream.)]
      (.write out head)
      (.write out bytes)
      (.write out tail)
      (.toByteArray out))))


(defn- upload-request
  [{:keys [session token]} ^bytes file-bytes filename content-type]
  (let [boundary (str "test-boundary-" (random-uuid))
        body     (multipart-body boundary "file" filename content-type file-bytes)]
    (cond-> {:request-method :post
             :uri            "/api/v1/assets"
             :headers        (cond-> {"content-type"   (str "multipart/form-data; boundary=" boundary)
                                      "content-length" (str (alength body))}
                               token (assoc "authorization" (str "Bearer " token)))
             :body           (ByteArrayInputStream. body)}
      session (assoc :session session))))


(defn- get-request
  [{:keys [session token]} hash]
  (cond-> {:request-method :get :uri (str "/api/v1/assets/" hash)
           :headers (cond-> {} token (assoc "authorization" (str "Bearer " token)))}
    session (assoc :session session)))


(defn- test-handler
  [conn & {:keys [max-upload-bytes]}]
  (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) (in-memory-config :max-upload-bytes max-upload-bytes)
                       (test-store) *secure-store* (disabled-mailer)))


(deftest routes-require-a-live-actor
  (testing "unauthenticated POST and GET are both rejected before any body
            parsing or store access happens"
    (let [conn    (common-db/create-conn)
          handler (test-handler conn)]
      (is (= 401 (:status (handler (upload-request {} png-signature-bytes "photo.png" "image/png")))))
      (is (= 401 (:status (handler (get-request {} "0000000000000000000000000000000000000000000000000000000000000000"))))))))


(deftest upload-and-serve-round-trip-via-session
  (testing "a valid PNG upload is stored, hashed correctly, recorded via
            :asset/create through the same write path POST /ops uses, and
            served back byte-identical"
    (let [conn    (common-db/create-conn)
          handler (test-handler conn)]
      (active-user! "uploader-uid")
      (let [session        {:user/uid "uploader-uid"}
            upload-result  (handler (upload-request {:session session} png-signature-bytes "photo.png" "image/png"))
            expected-hash  (sha256-hex png-signature-bytes)]
        (is (= 201 (:status upload-result)))
        (is (= expected-hash (:hash (:body upload-result))))
        (is (= "image/png" (:contentType (:body upload-result))))
        (is (= (alength ^bytes png-signature-bytes) (:size (:body upload-result))))

        (testing ":asset/create was recorded with the uploader derived from the
                  authenticated actor, not any client-supplied value"
          (let [entity (d/entity @conn [:asset/hash expected-hash])]
            (is (some? entity))
            (is (= "uploader-uid" (:asset/uploader entity)))
            (is (= "photo.png" (:asset/filename entity)))))

        (testing "GET serves it back byte-identical with the right headers"
          (let [get-result (handler (get-request {:session session} expected-hash))]
            (is (= 200 (:status get-result)))
            (is (= "image/png" (get-in get-result [:headers "Content-Type"])))
            (is (= "inline" (get-in get-result [:headers "Content-Disposition"])))
            (is (= (slurp (:body get-result) :encoding "ISO-8859-1")
                   (String. ^bytes png-signature-bytes "ISO-8859-1")))))

        (testing "GET with a well-formed but unknown hash 404s"
          (is (= 404 (:status (handler (get-request {:session session} (sha256-hex (byte-array [9 9 9]))))))))))))


(deftest upload-and-serve-round-trip-via-bearer-token
  (testing "the same round trip works entirely over a PAT Bearer token - no
            session at all, docs/adr/0003's dual-auth guarantee extended to
            assets, a genuine capability addition over web/assets.clj's
            session-only routes"
    (let [conn    (common-db/create-conn)
          handler (test-handler conn)]
      (active-user! "uploader-uid")
      (let [token         (:token/value (api-tokens/make! *secure-store* "uploader-uid" {:access :write}))
            upload-result (handler (upload-request {:token token} png-signature-bytes "photo.png" "image/png"))
            expected-hash (sha256-hex png-signature-bytes)]
        (is (= 201 (:status upload-result)))
        (let [get-result (handler (get-request {:token token} expected-hash))]
          (is (= 200 (:status get-result)))
          (is (= (slurp (:body get-result) :encoding "ISO-8859-1")
                 (String. ^bytes png-signature-bytes "ISO-8859-1"))))))))


(deftest oversized-upload-is-rejected
  (testing "a file over the configured max is rejected with 413 and leaves no
            recorded asset entity - Content-Length is checked before
            multipart parsing ever starts"
    (let [conn    (common-db/create-conn)
          handler (test-handler conn :max-upload-bytes 8)]
      (active-user! "uploader-uid")
      (let [result (handler (upload-request {:session {:user/uid "uploader-uid"}} png-signature-bytes "photo.png" "image/png"))]
        (is (= 413 (:status result)))
        (is (= "urn:athens:problem:file-too-large" (get-in result [:body :type])))
        (is (zero? (count (d/q '[:find [?e ...] :where [?e :asset/hash]] @conn))))))))


(deftest unrecognized-content-type-is-rejected
  (testing "bytes not matching any allowlisted magic-bytes signature are
            rejected with 415, regardless of the client's declared
            Content-Type or filename extension"
    (let [conn    (common-db/create-conn)
          handler (test-handler conn)]
      (active-user! "uploader-uid")
      (let [not-really-an-image (byte-array [1 2 3 4 5 6 7 8])
            result (handler (upload-request {:session {:user/uid "uploader-uid"}} not-really-an-image "photo.png" "image/png"))]
        (is (= 415 (:status result)))
        (is (zero? (count (d/q '[:find [?e ...] :where [?e :asset/hash]] @conn))))))))


(deftest a-file-is-served-as-what-it-is-not-as-the-graph-says
  (testing "an op may claim any type and name for a stored file; the browser
            must never be told to run one as a page of this origin"
    (let [conn    (common-db/create-conn)
          store   (test-store)
          handler (api-v1/make-handler {:conn conn} (op-log-helpers/new-op-log) (in-memory-config) store *secure-store* (disabled-mailer))
          _       (active-user! "uploader-uid")
          served  (fn [^bytes bs claimed-type claimed-name]
                    (let [hash (web.assets/store! store bs)]
                      (d/transact! conn [{:asset/hash hash :asset/content-type claimed-type :asset/filename claimed-name}])
                      (handler (get-request {:session {:user/uid "uploader-uid"}} hash))))]
      (let [{:keys [headers body]} (served (.getBytes "<script>alert(1)</script>") "text/html" "a\"; x=\"\r\nSet-Cookie: b=c")]
        (is (= "application/octet-stream" (get headers "Content-Type")))
        (is (= "nosniff" (get headers "X-Content-Type-Options")))
        (is (re-matches #"attachment; filename=\"[^\"\r\n]*\"" (get headers "Content-Disposition")))
        (is (= "<script>alert(1)</script>" (slurp body)) "the bytes read to detect the type are still served"))
      (testing "a real image claimed to be a page is an image"
        (is (= "image/png" (get-in (served png-signature-bytes "text/html" "x.html") [:headers "Content-Type"])))))))


(deftest files-on-the-disk-are-encrypted
  (let [base-path (str (Files/createTempDirectory "athens-test-assets" (make-array FileAttribute 0)) "/")
        key-of    "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        store     #(web.assets/make-store {:backend :disk :disk {:base-path base-path}} % nil)
        served    (fn [store hash]
                    (let [{:keys [stream size]} (web.assets/fetch store hash)
                          text (slurp stream)]
                      (is (= size (count text)))
                      text))
        on-disk   #(mapv slurp (filter (fn [file] (.isFile ^java.io.File file)) (file-seq (io/file base-path))))
        old       (web.assets/store! (store nil) (.getBytes "an old secret"))
        encrypted (store key-of)
        new       (web.assets/store! encrypted (.getBytes "a new secret"))]
    (testing "also those from before there was a key"
      (is (= 2 (count (on-disk))))
      (is (not-any? #(re-find #"secret" %) (on-disk))))
    (testing "and served as they were, after another start too"
      (doseq [store [encrypted (store key-of)]]
        (is (= "an old secret" (served store old)))
        (is (= "a new secret" (served store new)))))
    (testing "one cannot take the place of another"
      (let [file #(io/file base-path (subs % 0 2) (subs % 2 4) %)]
        (io/copy (file old) (file new))
        (is (thrown? java.security.GeneralSecurityException (web.assets/fetch encrypted new)))))))


(deftest each-graph-has-its-own-files-in-a-bucket
  (let [bucket (atom (sorted-map))
        ;; Answers with two objects at a time, as a real one does with a thousand.
        invoke (fn [_ {:keys [op] {object-key :Key :keys [Prefix Body]} :request}]
                 (case op
                   :HeadObject    (if (@bucket object-key) {} {:cognitect.anomalies/category :cognitect.anomalies/not-found})
                   :PutObject     (do (swap! bucket assoc object-key (slurp Body)) {})
                   :ListObjectsV2 {:Contents (into [] (comp (filter #(str/starts-with? % (str Prefix))) (map #(hash-map :Key %)) (take 2)) (keys @bucket))}
                   :DeleteObject  (do (swap! bucket dissoc object-key) {})))
        store  #(web.assets/make-store {:backend :s3 :s3 {:bucket "b"}} nil %)]
    (with-redefs [aws/invoke invoke]
      (let [[first-one one two] (map store [nil "graph-one" "graph-two"])
            hash (web.assets/store! one (.getBytes "a picture"))]
        (is (= [false true false] (map #(web.assets/exists? % hash) [first-one one two])))
        (doseq [text ["b" "c"]] (web.assets/store! one (.getBytes text)))
        (let [others [(web.assets/store! first-one (.getBytes "a picture")) (str "graph-two/" (web.assets/store! two (.getBytes "a picture")))]]
          (testing "and only those of one are deleted, however many there are"
            (web.assets/delete-all! one)
            (is (= (set others) (set (keys @bucket)))))))
      (testing "says so when some may be left"
        (with-redefs [aws/invoke (fn [_ _] {:cognitect.anomalies/category :cognitect.anomalies/fault})]
          (is (thrown? Exception (web.assets/delete-all! (store "graph-one")))))))))
