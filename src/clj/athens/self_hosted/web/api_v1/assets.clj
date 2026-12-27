(ns athens.self-hosted.web.api-v1.assets
  "Upload/serve under /api/v1 - a session, or a token: one that can write for an
  upload (docs/adr/0003, docs/adr/0017), same capability as web/assets.clj (same size cap, same
  magic-bytes content-type detection, same AssetStore - see that
  namespace for the storage design itself, not repeated here). The one
  deliberate behavior change from the port: upload now submits its
  :asset/create metadata op through graph-api/submit-op! (the same path
  POST /api/v1/ops already uses) instead of calling
  web.datascript/process-event! directly - ADR-0002's 'single write
  vocabulary', extended to this one remaining direct-process-event!
  caller, not a second, independently-authorized write path. This also
  means the op's own role gate (op-type-role-authorized?) and the
  asset-blob-exists guard (graph_api.clj's asset-create-blobs-exist?)
  apply here for free, already correct rather than re-derived.

  The Content-Length pre-check runs BEFORE multipart parsing ever starts
  (reitit's :middleware vector is left-to-right outermost-first - see
  api-v1.clj's own note on this), rejecting an over-declared upload
  without ever writing a tempfile for it."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.lib.problem.core              :as problem]
    [athens.self-hosted.graph-api         :as graph-api]
    [athens.self-hosted.web.api-v1.schema :as v1-schema]
    [athens.self-hosted.web.assets        :as web.assets]
    [clojure.java.io                      :as io]
    [clojure.string                       :as str]
    [datascript.core                      :as d]
    [ring.middleware.multipart-params     :as multipart-params])
  (:import
    (java.io
      BufferedInputStream
      File)
    (java.nio.file
      Files)))


(defn- read-all-bytes
  ^bytes [^File f]
  (Files/readAllBytes (.toPath f)))


(defn- wrap-max-upload-size
  "Rejects (413) before multipart-params/wrap-multipart-params ever parses
  the body or writes a tempfile, whenever the client declares its size
  upfront via Content-Length. Not sufficient alone (a chunked-encoding
  request has no Content-Length) - upload-handler re-checks the actual
  parsed tempfile size too, see there."
  [handler max-bytes]
  (fn [request]
    (let [declared (some-> (get-in request [:headers "content-length"]) parse-long)]
      (if (and declared (> declared max-bytes))
        (problem/problem 413 :file-too-large (str "File too large - max " max-bytes " bytes."))
        (handler request)))))


(defn- upload-handler
  [asset-store api max-bytes]
  (fn [{:keys [actor params]}]
    (let [{:strs [file]}                     params
          {:keys [tempfile filename size]}   file]
      (cond
        (nil? tempfile)
        (problem/validation-failed "No file provided (expected multipart field \"file\").")

        (and size (> size max-bytes))
        (do (io/delete-file tempfile true)
            (problem/problem 413 :file-too-large (str "File too large - max " max-bytes " bytes.")))

        :else
        (let [bs (read-all-bytes tempfile)]
          (io/delete-file tempfile true)
          (if-let [content-type (web.assets/detect-content-type bs)]
            (let [hash      (web.assets/store! asset-store bs)
                  safe-name (web.assets/sanitize-filename filename)
                  op        (atomic-graph-ops/make-asset-create-op hash safe-name content-type (alength bs))
                  result    (graph-api/submit-op! api actor op)]
              (if (= :accepted (:event/status result))
                {:status 201
                 :body   {:asset/hash         hash
                          :asset/filename     safe-name
                          :asset/content-type content-type
                          :asset/size         (alength bs)}}
                (problem/problem 400 :rejected (:reject/reason result))))
            (problem/problem 415 :unsupported-media-type "Unrecognized or unsupported file type.")))))))


(defn- serve-handler
  [conn asset-store]
  (fn [{:keys [parameters]}]
    (let [hash   (get-in parameters [:path :hash])
          db     (when (web.assets/valid-hash? hash) @conn)
          eid    (when db (common-db/e-by-av db :asset/hash hash))
          entity (when eid (d/entity db eid))]
      (if-not entity
        (problem/not-found "Asset not found.")
        (if-let [{:keys [stream size]} (web.assets/fetch asset-store hash)]
          ;; The type and name in the graph are whatever the op said, so
          ;; neither is used as it is: a page served as an image's type, or
          ;; as HTML, would run in this origin.
          (let [stream       (BufferedInputStream. stream)
                content-type (or (web.assets/peek-content-type stream)
                                 "application/octet-stream")
                image?       (str/starts-with? content-type "image/")]
            {:status  200
             :headers {"Content-Type"        content-type
                       "Content-Disposition" (if image?
                                               "inline"
                                               (str "attachment; filename=\""
                                                    (web.assets/sanitize-filename (:asset/filename entity))
                                                    "\""))
                       "X-Content-Type-Options" "nosniff"
                       "Cache-Control"       "private, max-age=31536000, immutable"
                       "Content-Length"      (str size)}
             :body    stream})
          ;; Metadata exists but the blob doesn't - store misconfigured/
          ;; wiped out from under the db, not a normal 404, but the
          ;; caller-facing response is the same either way.
          (problem/not-found "Asset not found."))))))


(defn routes
  [datascript asset-store api max-bytes]
  (let [conn (:conn datascript)]
    ["/assets"
     {:tags ["Files"]}
     [""
      {:post {:access :write
              :openapi     {:operationId "uploadFile"
                            :requestBody {:required true
                                          :content  {"multipart/form-data"
                                                     {:schema {:type       "object"
                                                               :required   ["file"]
                                                               :properties {:file {:type "string" :format "binary"}}}}}}}
              :summary     "Upload a file"
              :description "Show it in a block with `![](/api/v1/assets/{hash})`, or link to it."
              :middleware  [[wrap-max-upload-size max-bytes] multipart-params/wrap-multipart-params]
              :responses   (merge {201 {:body v1-schema/asset-created}} (v1-schema/problems 403 413 415))
              :handler     (upload-handler asset-store api max-bytes)}}]

     ["/:hash"
      {:get {:access :read
             :openapi    {:operationId "getFile"
                          :responses   {200 {:description "The file."
                                             :content     {"*/*" {:schema {:type "string" :format "binary"}}}}}}
             :summary    "A file"
             :parameters {:path v1-schema/hash-path}
             :responses  (v1-schema/problems 404)
             :handler    (serve-handler conn asset-store)}}]]))
