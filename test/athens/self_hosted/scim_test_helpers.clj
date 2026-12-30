(ns athens.self-hosted.scim-test-helpers
  "Requests as directories send them."
  (:require
    [clojure.data.json :as json]
    [clojure.string    :as str])
  (:import
    (java.io
      ByteArrayInputStream)
    (java.net
      URLEncoder)))


(def user "urn:ietf:params:scim:schemas:core:2.0:User")
(def group "urn:ietf:params:scim:schemas:core:2.0:Group")


(defn ask
  "What the handler answers, with its `:body` read. `method` is a keyword, `path` what comes
  after /scim/v2, and `body` a map, a text or nil."
  ([handler method path]
   (ask handler method path nil))
  ([handler method path body]
   (let [[uri query] (str/split path #"\?" 2)
         answer      (handler {:request-method method
                               :scheme         :https
                               :uri            (str "/scim/v2" uri)
                               :query-string   query
                               :headers        {"host" "athens.example.com" "content-type" "application/scim+json"
                                                "authorization" "Bearer the-token"}
                               :body           (some-> (if (map? body) (json/write-str body) body)
                                                       ^String (identity) (.getBytes "UTF-8") ByteArrayInputStream.)})]
     (update answer :body #(some-> % not-empty json/read-str)))))


(defn having
  "The end of an address that asks for those of which this filter is true."
  [filter]
  (str "?filter=" (URLEncoder/encode ^String filter "UTF-8")))


(defn patch
  "The body of a change that has these operations."
  [& operations]
  {:schemas ["urn:ietf:params:scim:api:messages:2.0:PatchOp"] :Operations operations})
