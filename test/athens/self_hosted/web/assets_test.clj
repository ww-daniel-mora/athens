(ns athens.self-hosted.web.assets-test
  (:require
    [athens.common-db              :as common-db]
    [athens.self-hosted.secure-store-test-helpers :as helpers]
    [athens.self-hosted.web.assets :as web.assets]
    [clojure.test                  :as t :refer [deftest is testing]]
    [datascript.core               :as d])
  (:import
    (java.io ByteArrayInputStream)
    (java.nio.file Files)
    (java.nio.file.attribute FileAttribute)
    (java.security MessageDigest)))


(defn- test-store
  []
  (web.assets/make-store
    {:backend :disk
     :disk    {:base-path (str (Files/createTempDirectory "athens-test-assets" (make-array FileAttribute 0)) "/")}}))


(defn- in-memory-config
  [& {:keys [max-upload-bytes]}]
  {:config (cond-> {:in-memory? true}
             max-upload-bytes (assoc :assets {:max-upload-bytes max-upload-bytes}))})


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
          out  (java.io.ByteArrayOutputStream.)]
      (.write out head)
      (.write out bytes)
      (.write out tail)
      (.toByteArray out))))


(defn- upload-request
  [session ^bytes file-bytes filename content-type]
  (let [boundary (str "test-boundary-" (random-uuid))
        body     (multipart-body boundary "file" filename content-type file-bytes)]
    {:request-method :post
     :uri            "/api/assets"
     :session        session
     :headers        {"content-type"   (str "multipart/form-data; boundary=" boundary)
                       "content-length" (str (alength body))}
     :body           (ByteArrayInputStream. body)}))


(defn- get-request
  [session hash]
  {:request-method :get :uri (str "/api/assets/" hash) :session session :headers {}})


(deftest routes-require-a-live-active-session
  (testing "unauthenticated POST and GET are both rejected before any body
            parsing or store access happens"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          handler    (web.assets/make-routes datascript nil (in-memory-config)
                                             (test-store) *secure-store*)]
      (is (= 401 (:status (handler (upload-request nil png-signature-bytes "photo.png" "image/png")))))
      (is (= 401 (:status (handler (get-request nil "0000000000000000000000000000000000000000000000000000000000000000"))))))))


(deftest upload-and-serve-round-trip
  (testing "a valid PNG upload is stored, hashed correctly, recorded via
            :asset/create, and served back byte-identical"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          handler    (web.assets/make-routes datascript nil (in-memory-config)
                                             (test-store) *secure-store*)]
      (active-user! "uploader-uid")
      (let [session        {:user/uid "uploader-uid"}
            upload-result  (handler (upload-request session png-signature-bytes "photo.png" "image/png"))
            expected-hash  (sha256-hex png-signature-bytes)]
        (is (= 200 (:status upload-result)))
        (is (= expected-hash (:asset/hash (:body upload-result))))
        (is (= "image/png" (:asset/content-type (:body upload-result))))
        (is (= (alength ^bytes png-signature-bytes) (:asset/size (:body upload-result))))

        (testing ":asset/create was recorded with the uploader derived from the
                  authenticated session, not any client-supplied value"
          (let [entity (d/entity @conn [:asset/hash expected-hash])]
            (is (some? entity))
            (is (= "uploader-uid" (:asset/uploader entity)))
            (is (= "photo.png" (:asset/filename entity)))))

        (testing "re-uploading identical bytes dedupes to the same hash, one entity"
          (let [second (handler (upload-request session png-signature-bytes "photo-again.png" "image/png"))]
            (is (= 200 (:status second)))
            (is (= expected-hash (:asset/hash (:body second))))
            (is (= 1 (count (d/q '[:find [?e ...] :where [?e :asset/hash]] @conn))))))

        (testing "GET serves it back byte-identical with the right headers"
          (let [get-result (handler (get-request session expected-hash))]
            (is (= 200 (:status get-result)))
            (is (= "image/png" (get-in get-result [:headers "Content-Type"])))
            (is (= "inline" (get-in get-result [:headers "Content-Disposition"])))
            (is (= (slurp (:body get-result) :encoding "ISO-8859-1")
                   (String. ^bytes png-signature-bytes "ISO-8859-1")))))

        (testing "GET with a well-formed but unknown hash 404s"
          (is (= 404 (:status (handler (get-request session (sha256-hex (byte-array [9 9 9]))))))))))))


(deftest oversized-upload-is-rejected
  (testing "a file over the configured max is rejected with 413 and leaves no
            recorded asset entity"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          handler    (web.assets/make-routes datascript nil (in-memory-config :max-upload-bytes 8)
                                             (test-store) *secure-store*)]
      (active-user! "uploader-uid")
      (let [result (handler (upload-request {:user/uid "uploader-uid"} png-signature-bytes "photo.png" "image/png"))]
        (is (= 413 (:status result)))
        (is (zero? (count (d/q '[:find [?e ...] :where [?e :asset/hash]] @conn))))))))


(deftest unrecognized-content-type-is-rejected
  (testing "bytes not matching any allowlisted magic-bytes signature are
            rejected with 415, regardless of the client's declared
            Content-Type or filename extension"
    (let [conn       (common-db/create-conn)
          datascript {:conn conn}
          handler    (web.assets/make-routes datascript nil (in-memory-config)
                                             (test-store) *secure-store*)]
      (active-user! "uploader-uid")
      (let [not-really-an-image (byte-array [1 2 3 4 5 6 7 8])
            result (handler (upload-request {:user/uid "uploader-uid"} not-really-an-image "photo.png" "image/png"))]
        (is (= 415 (:status result)))
        (is (zero? (count (d/q '[:find [?e ...] :where [?e :asset/hash]] @conn))))))))
