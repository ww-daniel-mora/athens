(ns athens.self-hosted.web.api-v1
  "Every route under `/api/v1`. Any program can use them, with a token or with the
  session cookie: see `actor`. How they answer is in `collection` for lists, in
  `problem` for errors, and in `edge` for names. What they are for is said with each
  route, and `reference` makes the documentation from that.

  The routes need the body and the query to be read already, which `components.web`
  does for all of the server."
  (:require
    [athens.common.utils :as utils]
    [athens.self-hosted.graph-api           :as graph-api]
    [athens.self-hosted.tracing             :as tracing]
    [athens.self-hosted.web.api-v1.actor    :as actor]
    [athens.self-hosted.web.api-v1.admin    :as v1-admin]
    [athens.self-hosted.web.api-v1.assets   :as v1-assets]
    [athens.self-hosted.web.api-v1.auth     :as v1-auth]
    [athens.self-hosted.web.api-v1.collection :as collection]
    [athens.self-hosted.web.api-v1.edge     :as edge]
    [athens.self-hosted.web.api-v1.instance-features :as v1-instance-features]
    [athens.self-hosted.web.api-v1.ops      :as ops]
    [athens.self-hosted.web.api-v1.problem  :as problem]
    [athens.self-hosted.web.api-v1.reference :as reference]
    [athens.self-hosted.web.api-v1.schema   :as v1-schema]
    [athens.self-hosted.web.api-v1.telemetry :as v1-telemetry]
    [athens.self-hosted.web.api-v1.tokens   :as v1-tokens]
    [athens.self-hosted.web.api-v1.users    :as v1-users]
    [athens.self-hosted.web.assets          :as web.assets]
    [clojure.string                         :as string]
    [reitit.ring                            :as ring]
    [reitit.ring.coercion                   :as rrc]
    [reitit.swagger-ui                      :as swagger-ui])
  (:import
    (java.time
      Instant)))


(defn- whoami-handler
  [{:keys [actor]}]
  {:status 200 :body actor})


(defn- ops-handler
  [api]
  (fn [{:keys [actor] {:keys [body]} :parameters}]
    (if-some [op (ops/as-one body)]
      (let [{:event/keys [id status seq] :reject/keys [reason data]}
            (graph-api/submit-op! api actor op (or (:id body) (utils/gen-event-id)))]
        (cond
          (= :accepted status) {:status 200 :body {:id id :seq seq}}
          (:auth-error data)   (problem/forbidden reason)
          :else                (problem/problem 409 :conflict (str reason))))
      (problem/validation-failed "The texts have too many links for one request. Send them in several."))))


(defn- pages-list-handler
  [api]
  (fn [{:keys [parameters]}]
    (collection/answer (:query parameters)
                       {:list-name       "pages"
                        :position        :page/title
                        :position-schema :string
                        :fetch           #(graph-api/list-pages api %1 %2)})))


(defn- no-page
  [title]
  (problem/not-found (str "No page titled \"" title "\".")))


(defn- page-read-handler
  [api]
  (fn [{:keys [parameters]}]
    (let [title (get-in parameters [:path :title])]
      (if-let [page (graph-api/read-page api title)]
        {:status 200 :body page}
        (no-page title)))))


(defn- page-versions-handler
  [api]
  (fn [{{{:keys [title]} :path query :query} :parameters}]
    (if-some [uid (graph-api/page-uid api title)]
      (collection/answer query
                         {:list-name       ["history" uid]
                          :position        :version/seq
                          :position-schema pos-int?
                          :fetch           #(graph-api/page-versions api uid (cond-> {:limit %2} %1 (assoc :before %1)))})
      (no-page title))))


(defn- page-version-handler
  [api]
  (fn [{{{:keys [title seq]} :path} :parameters}]
    (if-some [page (when-some [uid (graph-api/page-uid api title)]
                     (graph-api/read-page-version api uid seq))]
      {:status 200 :body page}
      (problem/not-found (str "The page \"" title "\" has no version " seq ".")))))


(defn- block-read-handler
  [api]
  (fn [{:keys [parameters]}]
    (let [uid (get-in parameters [:path :uid])]
      (if-let [block (graph-api/read-block api uid)]
        {:status 200 :body block}
        (problem/not-found (str "No block with uid \"" uid "\"."))))))


(def ^:private find-query
  (into collection/query
        [[:text {:optional true :description "Text that is in the block, in upper or lower case."} [:string {:min 1 :max 1000}]]
         [:linksTo {:optional true :description "The title of a page that the block links to."} :string]
         [:linksToBlock {:optional true :description "The uid of a block that the block refers to."} :string]
         [:mentions {:optional true :description "A title that is in the block without a link."} [:string {:min 1 :max 1000}]]
         [:property {:optional true :description "The name of a property that the block is the value of."} :string]
         [:editedFrom {:optional true :description "For blocks with an edit at this time or later."} v1-schema/time-asked]
         [:editedBefore {:optional true :description "With `editedFrom`: and before this time."} v1-schema/time-asked]]))


(defn- find-handler
  [api]
  (fn [{{:keys [query]} :parameters}]
    (let [ms      #(some-> % Instant/parse .toEpochMilli)
          filters (-> (dissoc query :limit :cursor)
                      (update :edited-from ms)
                      (update :edited-before ms))]
      (update-in (collection/answer query
                                    {:list-name       ["blocks" (into (sorted-map) (remove (comp nil? val)) filters)]
                                     :position        :place
                                     :position-schema [:tuple nat-int? :string]
                                     :fetch           #(graph-api/find-blocks api filters %1 %2)})
                 [:body :data] (partial mapv #(dissoc % :place))))))


(def ^:private links-query
  (into collection/query
        [[:near {:optional true :description "The title of a page. Gives the links between the pages that are near it."} :string]
         [:distance {:optional true :description "With `near`: how many links away, in any direction."} [:int {:min 1 :max 5 :default 1}]]]))


(defn- links-handler
  [api]
  (fn [{{:keys [query]} :parameters}]
    (let [{:keys [near] :as filters} (select-keys query [:near :distance])]
      (if (and near (nil? (graph-api/page-uid api near)))
        (no-page near)
        (collection/answer query
                           {:list-name       ["links" (into (sorted-map) filters)]
                            :position        (fn [{:link/keys [from to]}] [(:page/uid from) (:page/uid to)])
                            :position-schema [:tuple :string :string]
                            :fetch           #(graph-api/list-links api filters %1 %2)})))))


(defn- blocks-of-type
  "`title-of` gives the title of the type, from the request."
  [api title-of]
  (fn [{:keys [parameters]}]
    (let [title (title-of parameters)]
      (collection/answer (:query parameters)
                         {:list-name       ["type" title]
                          :position        :block/uid
                          :position-schema :string
                          :fetch           #(graph-api/list-blocks-by-property api ":entity/type" (str "[[" title "]]") %1 %2)}))))


(defn make-router
  [datascript op-log config asset-store secure-store invitation-mailer]
  (let [api (graph-api/new-graph-api datascript op-log config asset-store)]
    (ring/router
      [;; Without an account: how to use the API is no secret.
       ["/api/v1"
        {:no-doc true}
        ["/openapi.json" {:get {:handler reference/handler}}]
        ["/docs/*" {:get {:handler (swagger-ui/create-swagger-ui-handler {:url "/api/v1/openapi.json"})}}]]

       ;; Without an account: these are how to get to one.
       ["/api/v1"
        {:middleware [tracing/wrap-route
                      edge/wrap-invalid
                      rrc/coerce-request-middleware
                      rrc/coerce-response-middleware
                      edge/refuse-unasked
                      edge/wrap-names]
         :coercion   edge/coercion
         :responses  (v1-schema/problems 400)}
        (v1-auth/routes secure-store config invitation-mailer)]

       ["/api/v1"
        ;; wrap-actor MUST precede the coercion middlewares in this vector
        ;; (reitit applies :middleware left-to-right, outermost first) -
        ;; coercion is what turns a malformed/missing request body into a
        ;; 400, and an unauthenticated caller must get a 401 before that
        ;; check ever runs, not a schema-validation error disclosed ahead
        ;; of authentication. Verified directly: with coercion applied via
        ;; the router-level :data (outside every route's own :middleware)
        ;; instead, an unauthenticated POST /api/v1/ops with an empty body
        ;; got 400, not 401.
        {:middleware [tracing/wrap-route
                      [actor/wrap-actor secure-store]
                      problem/wrap-unavailable
                      edge/wrap-invalid
                      rrc/coerce-request-middleware
                      rrc/coerce-response-middleware
                      edge/refuse-unasked
                      edge/wrap-names]
         :coercion   edge/coercion
         :responses  (v1-schema/problems 400 401 503)}

        ["/whoami"
         {:get {:openapi   {:operationId "getMyAccount"}
                :tags      ["Signing in"]
                :summary   "Your account"
                :responses {200 {:body v1-schema/account}}
                :handler   whoami-handler}}]

        [""
         {:tags ["Graph"]}
         ["/ops"
          {:post {:openapi     {:operationId "change"}
                  :summary     "Change pages and blocks"
                  :description "Everyone who has the graph open sees the change at once."
                  :parameters  {:body ops/request}
                  :responses   (merge {200 {:body ops/saved}} (v1-schema/problems 403 409))
                  :handler     (ops-handler api)}}]

         ["/pages"
          {:get {:openapi    {:operationId "listPages"}
                 :summary    "Every page, by title"
                 :parameters {:query collection/query}
                 :responses  {200 {:body (collection/of v1-schema/page-summary)}}
                 :handler    (pages-list-handler api)}}]

         ["/pages/:title"
          {:get {:openapi    {:operationId "getPage"}
                 :summary    "A page with all its blocks"
                 :parameters {:path v1-schema/title-path}
                 :responses  (merge {200 {:body v1-schema/document}} (v1-schema/problems 404))
                 :handler    (page-read-handler api)}}]

         ["/pages/:title/history"
          {:get {:openapi    {:operationId "listPageChanges"}
                 :summary    "The changes to a page, newest first"
                 :parameters {:path v1-schema/title-path :query collection/query}
                 :responses  (merge {200 {:body (collection/of v1-schema/version)}} (v1-schema/problems 404))
                 :handler    (page-versions-handler api)}}]

         ["/pages/:title/history/:seq"
          {:get {:openapi     {:operationId "getPageAfterChange"}
                 :summary     "A page as it was after a change"
                 :description "The change can be any one, also one to another page."
                 :parameters  {:path v1-schema/version-path}
                 :responses   (merge {200 {:body v1-schema/document}} (v1-schema/problems 404))
                 :handler     (page-version-handler api)}}]

         ["/blocks"
          {:get {:openapi     {:operationId "listBlocks"}
                 :summary     "Find blocks, the newest first"
                 :description "Without a filter this is every block. With several, those that fit all of them."
                 :parameters  {:query find-query}
                 :responses   {200 {:body (collection/of v1-schema/found-block)}}
                 :handler     (find-handler api)}}]

         ["/blocks/:uid"
          {:get {:openapi    {:operationId "getBlock"}
                 :summary    "A block with all that is under it"
                 :parameters {:path v1-schema/uid-path}
                 :responses  (merge {200 {:body v1-schema/document}} (v1-schema/problems 404))
                 :handler    (block-read-handler api)}}]

         ["/links"
          {:get {:openapi     {:operationId "listLinks"}
                 :summary     "Which pages link to which"
                 :description "The map of the graph, without the blocks."
                 :parameters  {:query links-query}
                 :responses   (merge {200 {:body (collection/of v1-schema/link)}} (v1-schema/problems 404))
                 :handler     (links-handler api)}}]

         ["/comments"
          {:get {:openapi    {:operationId "listComments"}
                 :summary    "Every comment"
                 :parameters {:query collection/query}
                 :responses  {200 {:body (collection/of v1-schema/document)}}
                 :handler    (blocks-of-type api (constantly "athens/comment"))}}]

         ["/types/:title/blocks"
          {:get {:openapi     {:operationId "listBlocksOfType"}
                 :summary     "Every block of a type"
                 :description "Types are made by the users, like Task."
                 :parameters  {:path v1-schema/title-path :query collection/query}
                 :responses   {200 {:body (collection/of v1-schema/document)}}
                 :handler     (blocks-of-type api #(get-in % [:path :title]))}}]]

        (v1-tokens/routes secure-store)
        (v1-admin/routes secure-store invitation-mailer datascript op-log config)
        (v1-instance-features/routes secure-store)
        (v1-users/routes secure-store)
        (v1-telemetry/routes)
        (v1-assets/routes datascript asset-store api
                          (or (-> config :config :assets :max-upload-bytes)
                              web.assets/default-max-upload-bytes))]])))


(defn make-handler
  [datascript op-log config asset-store secure-store invitation-mailer]
  (ring/ring-handler
    (make-router datascript op-log config asset-store secure-store invitation-mailer)
    (ring/create-default-handler
      {:not-found          (fn [{:keys [uri]}]
                             ;; Other addresses are not ours to answer.
                             (when (string/starts-with? uri "/api/v1/")
                               (problem/not-found (str "The API has no " uri "."))))
       :method-not-allowed (fn [{:keys [uri request-method]}]
                             (problem/problem 405 :method-not-allowed (str uri " has no " (string/upper-case (name request-method)) ".")))})))
