;; Writes docs/openapi.json, the reference of the API, from the routes.
(require '[athens.self-hosted.web.api-v1 :as api-v1]
         '[athens.self-hosted.web.api-v1.reference :as reference])


(spit "docs/openapi.json" (reference/text (api-v1/make-handler nil nil {:config {}} nil nil nil)))
