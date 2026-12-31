(ns athens.self-hosted.web.api-v1
  "Every route under `/api/v1`. Any program can use them, with a token or with the
  session cookie, and some only with the cookie: see `actor`. How they answer is in
  `collection` for lists, in `problem` for errors, and in `edge` for names. What they are
  for is said with each route, and `reference` makes the documentation from that.

  The routes need the body and the query to be read already, which `components.web`
  does for all of the server."
  (:require
    [athens.common.utils :as utils]
    [athens.lib.links.core :as links]
    [athens.lib.mcp-client.core             :as mcp-client]
    [athens.lib.problem.core                :as problem]
    [athens.self-hosted.graph-api           :as graph-api]
    [athens.self-hosted.near                :as near]
    [athens.self-hosted.setup               :as setup]
    [athens.self-hosted.tracing             :as tracing]
    [athens.self-hosted.web.api-v1.actor    :as actor]
    [athens.self-hosted.web.api-v1.admin    :as v1-admin]
    [athens.self-hosted.web.api-v1.answers  :as v1-answers]
    [athens.self-hosted.web.api-v1.assets   :as v1-assets]
    [athens.self-hosted.web.api-v1.auth     :as v1-auth]
    [athens.self-hosted.web.api-v1.collection :as collection]
    [athens.self-hosted.web.api-v1.connected-agents :as v1-connected-agents]
    [athens.self-hosted.web.api-v1.edge     :as edge]
    [athens.self-hosted.web.api-v1.graphs   :as v1-graphs]
    [athens.self-hosted.web.api-v1.instance-features :as v1-instance-features]
    [athens.self-hosted.web.api-v1.mentions :as v1-mentions]
    [athens.self-hosted.web.api-v1.ops      :as ops]
    [athens.self-hosted.web.api-v1.reference :as reference]
    [athens.self-hosted.web.api-v1.rewrites :as v1-rewrites]
    [athens.self-hosted.web.api-v1.schema   :as v1-schema]
    [athens.self-hosted.web.api-v1.suggested-pages :as v1-suggested-pages]
    [athens.self-hosted.web.api-v1.telemetry :as v1-telemetry]
    [athens.self-hosted.web.api-v1.tokens   :as v1-tokens]
    [athens.self-hosted.web.api-v1.transcriptions :as v1-transcriptions]
    [athens.self-hosted.web.api-v1.users    :as v1-users]
    [athens.self-hosted.web.assets          :as web.assets]
    [athens.self-hosted.web.errors          :as errors]
    [clojure.string                         :as string]
    [reitit.core                            :as reitit]
    [reitit.ring                            :as ring]
    [reitit.ring.coercion                   :as rrc]
    [reitit.swagger-ui                      :as swagger-ui])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.time
      Instant)))


(defn- whoami-handler
  [{:keys [actor access]}]
  {:status 200 :body (cond-> actor access (assoc :access access))})


(def ^:private too-large
  #{:too-large :fluree/too-large})


(defn- ops-handler
  [api]
  (fn [{:keys [actor] {:keys [body]} :parameters}]
    (if-some [op (ops/as-one body)]
      (let [{:event/keys [id status seq] :reject/keys [reason data]}
            (graph-api/submit-op! api actor op (or (:id body) (utils/gen-event-id)) (ops/texts-read body))]
        (cond
          (= :accepted status) {:status 200 :body {:id id :seq seq}}
          (:auth-error data)   (problem/forbidden reason)
          (too-large (:type data)) (problem/problem 413 :too-large (str reason))
          :else                (problem/problem 409 :conflict (str reason))))
      (problem/validation-failed "The texts have too many links for one request. Send them in several."))))


(defn- no-page
  [& titles]
  (problem/not-found (str "No page titled " (string/join ", " (map #(str "\"" % "\"") titles)) ".")))


(defn- no-block
  [uid]
  (problem/not-found (str "No block with uid \"" uid "\".")))


(def ^:private near-page
  [:near {:optional true :description "The title of a page: only what is around it. Send it again for each of several pages, at most 50."}
   [:or :string [:vector {:min 1 :max 50} :string]]])


(defn- with-titles
  "The query with `:near` as a list, each title once."
  [{:keys [near] :as query}]
  (cond-> query
    near (assoc :near (into [] (distinct) (if (string? near) [near] near)))))


(defn- distance
  [description]
  [:distance {:optional true :description description} [:int {:min 0 :max 5}]])


(defn- wrong-centre
  "The problem with what a request says about the centres of a list, or nil."
  [api {:keys [near near-block] :as query}]
  (cond
    (and near near-block)
    (problem/validation-failed "A list has one kind of centre: `near` or `nearBlock`.")

    (and (not (or near near-block)) (some query [:distance :depth :order]))
    (problem/validation-failed "`distance`, `depth` and `order` need a centre: `near` or `nearBlock`.")

    (not-every? #(graph-api/page-uid api %) near)
    (apply no-page (remove #(graph-api/page-uid api %) near))

    (and near-block (nil? (graph-api/kind-of api near-block)))
    (no-block near-block)))


(def ^:private pages-query
  (into collection/query
        [[:text {:optional true :description "Text that is in the title, in upper or lower case."} [:string {:min 1 :max 1000}]]
         near-page
         (distance "With `near`: how many links away from the nearest of these pages, in any direction. 1 when you leave it out.")
         [:order {:optional    true
                  :description "`title` is what you get when you leave it out. `links` has the pages with the most links to them first, so the main ones."}
          [:enum "title" "links"]]]))


(defn- pages-list-handler
  [api]
  (fn [{{:keys [query]} :parameters}]
    (let [by-links? (= "links" (:order query))
          question  (cond-> (with-titles (select-keys query [:text :near :distance]))
                      by-links? (assoc :order :links))]
      (or (wrong-centre api (dissoc question :order))
          (collection/answer query
                             {:list-name       ["pages" (into (sorted-map) question)]
                              :position        (if by-links? graph-api/page-by-links :page/title)
                              :position-schema (if by-links? [:tuple :int :string] :string)
                              :fetch           #(graph-api/list-pages api question %1 %2)})))))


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


(defn- page-then
  "What `read` makes of a page as it was after a change, or the problem that it was not
  there."
  [api uid seq going-on? read]
  (if-some [version (graph-api/read-page-version api uid seq going-on?)]
    (read version)
    (problem/not-found (str "This page has no version " seq "."))))


(defn- page-version-handler
  [api]
  (fn [{{{:keys [title seq]} :path} :parameters}]
    (if-some [uid (graph-api/page-uid api title)]
      (page-then api uid seq false (fn [{:keys [page]}] {:status 200 :body page}))
      (no-page title))))


(defn- block-read-handler
  [api]
  (fn [{:keys [parameters]}]
    (let [uid (get-in parameters [:path :uid])]
      (if-let [block (graph-api/read-block api uid)]
        {:status 200 :body block}
        (no-block uid)))))


(def ^:private find-query
  (into collection/query
        [[:text {:optional true :description "Text that is in the block, in upper or lower case."} [:string {:min 1 :max 1000}]]
         [:linksTo {:optional true :description "The title of a page that the block links to."} :string]
         [:linksToBlock {:optional true :description "The uid of a block that the block refers to."} :string]
         [:mentions {:optional true :description "A title that is in the block without a link."} [:string {:min 1 :max 1000}]]
         [:property {:optional true :description "The name of a property that the block is the value of."} :string]
         [:editedFrom {:optional true :description "For blocks with an edit at this time or later."} v1-schema/time-asked]
         [:editedBefore {:optional true :description "With `editedFrom`: and before this time."} v1-schema/time-asked]]))


(def ^:private blocks-query
  (into find-query
        [[:like {:optional true :description "Blocks that mean something close to this text, also in other words, the closest first. Goes with the filters, not with a centre. What is not close enough is left out, and without a filter the list ends after 1000 blocks."} [:string {:min 1 :max 1000}]]
         near-page
         [:nearBlock {:optional true :description "The uid of a block: only what is around it, and the block itself. Or the uid of a page, which it keeps when it gets another title."} :string]
         (distance "With a centre: how many links away from the nearest one, in any direction. 0, the centre with all that is under it, when you leave it out.")
         [:depth {:optional true :description "With a centre: how many levels to go down. All of them when you leave it out."} nat-int?]
         [:order {:optional    true
                  :description "With a centre: `reading` goes down into each block before the next one, as a page is read, and is what you get when you leave it out. `nearest` has the highest blocks first."}
          [:enum "reading" "nearest"]]
         [:at {:optional    true
               :description "With one page as the centre: the page as it was after this change, a `seq` of its history. Without `distance` and what blocks are found by, and with null for the times."}
          pos-int?]]))


(defn- by-meaning
  "What `answer` gives, or the problem that the search by meaning has."
  [api {:keys [like near near-block at]} answer]
  (cond
    (or near near-block at)
    (problem/validation-failed "`like` looks in the whole graph, without `near`, `nearBlock` or `at`.")

    (string/blank? like)
    (problem/validation-failed "`like` needs a text.")

    (not (graph-api/finds-by-meaning? api))
    (problem/problem 409 :no-search-by-meaning "This Athens has no search by meaning. Whoever runs it can turn that on.")

    :else
    (try
      (answer)
      (catch ExceptionInfo ex
        (if (#{"meaning" "ai-service" "fluree"} (some-> ex ex-data :type namespace))
          (problem/problem 503 :unavailable (str "The search by meaning cannot answer now. " (ex-message ex) "."))
          (throw ex))))))


(defn- blocks-handler
  [api]
  (fn [{{:keys [query]} :parameters}]
    (let [{:keys [like near near-block order at] :as query} (with-titles query)
          going-on? (some? (:cursor query))
          ms       #(some-> % Instant/parse .toEpochMilli)
          around   (select-keys query [:near :near-block :distance :depth :order])
          filters  (-> (dissoc query :limit :cursor :near :near-block :distance :depth :order :at :like)
                       (update :edited-from ms)
                       (update :edited-before ms))
          question (cond-> (select-keys around [:distance :depth]) order (assoc :order (keyword order)))
          centres  (if near (map #(vector :node/title %) near) [[:block/uid near-block]])
          list     {:list-name ["blocks" (into (sorted-map) (remove (comp nil? val)) (merge filters around {:at at :like like}))]
                    :position  (comp force :place)}
          answer   (fn [position-schema fetch]
                     (let [{:keys [status] :as response} (collection/answer query (assoc list :position-schema position-schema :fetch fetch))]
                       (cond-> response
                         (= 200 status) (update-in [:body :data] (partial mapv #(dissoc % :place))))))]
      (or (wrong-centre api around)
          (cond
            like
            (by-meaning api query
                        (fn [] (answer [:tuple :double :string] #(graph-api/blocks-like api like filters %1 %2))))

            (and at (or (not (or (= 1 (count near)) (= :page (some->> near-block (graph-api/kind-of api)))))
                        (:distance query)
                        (some some? (vals filters))))
            (problem/validation-failed "`at` needs one page as the centre, and goes with `depth` and `order` only.")

            at
            (page-then api (or near-block (graph-api/page-uid api (first near))) at going-on?
                       (fn [{:keys [blocks]}] (answer near/place-schema #(blocks question %1 %2))))

            (or near near-block)
            (answer near/place-schema #(graph-api/blocks-near api centres question filters %1 %2))

            :else
            (answer [:tuple nat-int? :string] #(graph-api/find-blocks api filters %1 %2)))))))


(def ^:private links-query
  (into collection/query
        [near-page
         (distance "With `near`: only links between pages that are so many links away from one of these, in any direction. 1 when you leave it out.")]))


(defn- links-handler
  [api]
  (fn [{{:keys [query]} :parameters}]
    (let [filters (with-titles (select-keys query [:near :distance]))]
      (or (wrong-centre api filters)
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
                          :position        (some-fn :page/uid :block/uid)
                          :position-schema :string
                          :fetch           #(graph-api/list-blocks-by-property api ":entity/type" (links/page-link title) %1 %2)}))))


(defn make-router
  [datascript op-log config asset-store secure-store invitation-mailer {:keys [read-access-token meaning blocks-of erase-deleted! rename!]}]
  (let [graph (:graph (:connection op-log))
        api (graph-api/new-graph-api datascript op-log asset-store meaning)
        service (setup/current-services (:config config) secure-store)]
    (ring/router
      [;; Without an account: how to use the API is no secret.
       ["/api/v1"
        {:no-doc true :of-account true}
        ["/openapi.json" {:get {:handler reference/handler}}]
        ["/docs/*" {:get {:handler (swagger-ui/create-swagger-ui-handler {:url "/api/v1/openapi.json"})}}]]

       ;; Without an account: these are how to get to one.
       ["/api/v1"
        {:of-account true
         :middleware [tracing/wrap-route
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
                      errors/wrap-unavailable
                      [actor/wrap-actor secure-store read-access-token]
                      [actor/wrap-graph secure-store graph]
                      actor/wrap-access
                      edge/wrap-invalid
                      rrc/coerce-request-middleware
                      rrc/coerce-response-middleware
                      edge/refuse-unasked
                      edge/wrap-names]
         :coercion   edge/coercion
         :responses  (v1-schema/problems 400 401 503)}

        ["/whoami"
         {:of-account true
          :get {:access    :read
                :openapi   {:operationId "getMyAccount"}
                :tags      ["Signing in"]
                :summary   "Your account"
                :responses {200 {:body v1-schema/my-account}}
                :handler   whoami-handler}}]

        [""
         {:tags ["Graph"]}
         ["/ops"
          {:post {:access      :write
                  :openapi     {:operationId "change"}
                  :summary     "Change pages and blocks"
                  :description "Everyone who has the graph open sees the change at once."
                  :parameters  {:body ops/request}
                  :responses   (merge {200 {:body ops/saved}} (v1-schema/problems 403 409 413))
                  :handler     (ops-handler api)}}]

         ["/pages"
          {:get {:access :read
                 :openapi    {:operationId "listPages"}
                 :summary    "Every page, those with a text in the title, or those around one"
                 :parameters {:query pages-query}
                 :responses  (merge {200 {:body (collection/of v1-schema/page-summary)}} (v1-schema/problems 404))
                 :handler    (pages-list-handler api)}}]

         ["/pages/:title"
          {:get {:access :read
                 :openapi    {:operationId "getPage"}
                 :summary    "A page, without its blocks"
                 :description "`GET /blocks` with the title as `near` has its blocks."
                 :parameters {:path v1-schema/title-path}
                 :responses  (merge {200 {:body v1-schema/page-summary}} (v1-schema/problems 404))
                 :handler    (page-read-handler api)}}]

         ["/pages/:title/history"
          {:get {:access :read
                 :openapi    {:operationId "listPageChanges"}
                 :summary    "The changes to a page, newest first"
                 :parameters {:path v1-schema/title-path :query collection/query}
                 :responses  (merge {200 {:body (collection/of v1-schema/version)}} (v1-schema/problems 404))
                 :handler    (page-versions-handler api)}}]

         ["/pages/:title/history/:seq"
          {:get {:access :read
                 :openapi     {:operationId "getPageAfterChange"}
                 :summary     "A page as it was after a change, without its blocks"
                 :description "The change can be any one, also one to another page. `GET /blocks` with `near` and `at` has the blocks."
                 :parameters  {:path v1-schema/version-path}
                 :responses   (merge {200 {:body v1-schema/page-then}} (v1-schema/problems 404))
                 :handler     (page-version-handler api)}}]

         ["/blocks"
          {:get {:access :read
                 :openapi     {:operationId "listBlocks"}
                 :summary     "Find blocks, or read those around a page or a block"
                 :description "Without a filter this is every block, and with several those that fit all of them, the newest first, or with `like` the closest first.\n\nWith a centre, which is `near` or `nearBlock`, it is what is around that, the nearest first. Several pages can be the centre: they come first, in the order in which you name them. All that is under a page or a block is what has a `distance` of 0. Each block comes once and says what it is under with `parent`. In one tree it comes after that, so you can put the tree together again. Where `childCount` is more than what you got, `depth` or a filter left something out."
                 :parameters  {:query blocks-query}
                 :responses   (merge {200 {:body (collection/of v1-schema/found-block)}} (v1-schema/problems 404 409))
                 :handler     (blocks-handler api)}}]

         ["/blocks/:uid"
          {:get {:access :read
                 :openapi    {:operationId "getBlock"}
                 :summary    "A block, without what is under it"
                 :description "`GET /blocks` with the uid as `nearBlock` has that too."
                 :parameters {:path v1-schema/uid-path}
                 :responses  (merge {200 {:body v1-schema/block}} (v1-schema/problems 404))
                 :handler    (block-read-handler api)}}]

         ["/links"
          {:get {:access :read
                 :openapi     {:operationId "listLinks"}
                 :summary     "Which pages link to which"
                 :description "The map of the graph, without the blocks."
                 :parameters  {:query links-query}
                 :responses   (merge {200 {:body (collection/of v1-schema/link)}} (v1-schema/problems 404))
                 :handler     (links-handler api)}}]

         ["/comments"
          {:get {:access :read
                 :openapi    {:operationId "listComments"}
                 :summary    "Every comment"
                 :parameters {:query collection/query}
                 :responses  {200 {:body (collection/of v1-schema/page-or-block)}}
                 :handler    (blocks-of-type api (constantly "athens/comment"))}}]

         ["/types/:title/blocks"
          {:get {:access :read
                 :openapi     {:operationId "listBlocksOfType"}
                 :summary     "Every page and block of a type"
                 :description "Types are made by the users, like Task."
                 :parameters  {:path v1-schema/title-path :query collection/query}
                 :responses   {200 {:body (collection/of v1-schema/page-or-block)}}
                 :handler     (blocks-of-type api #(get-in % [:path :title]))}}]]

        (v1-tokens/routes secure-store)
        (v1-connected-agents/routes secure-store)
        (v1-admin/routes secure-store invitation-mailer datascript op-log config (or blocks-of (constantly nil)))
        (v1-instance-features/routes secure-store)
        (v1-users/routes secure-store graph (or rename! (fn [_ _ change-name!] (change-name!))))
        (v1-graphs/routes secure-store (-> config :config :fluree :ledger) (or erase-deleted! (constantly nil)))
        (v1-telemetry/routes)
        (v1-assets/routes datascript asset-store api
                          (or (-> config :config :assets :max-upload-bytes)
                              web.assets/default-max-upload-bytes))
        (v1-mentions/routes api)
        (v1-suggested-pages/routes api #(service :language-model :page-suggestions?))
        (v1-rewrites/routes #(service :language-model :text-cleanup?))
        (v1-answers/routes api secure-store graph #(service :language-model :ask?) (mcp-client/server (-> config :config :language-model :mcp-url)))
        (v1-transcriptions/routes #(service :transcription))]])))


(defn of-account?
  "Whether `handler`, from `make-handler`, has a route for this address that is not about
  a graph."
  [handler uri]
  (boolean (some-> (ring/get-router handler) (reitit/match-by-path uri) :data :of-account)))


(defn make-handler
  "The API with the content of one graph, the one that `op-log` is of.

  What an installation can do without: `:read-access-token` is that of `components.oidc`,
  and nil when no provider gives programs access. `:meaning` is what
  `athens.features.meaning.core/follow!` gives. Without it there is no search by meaning.
  `:blocks-of` is for `api-v1.admin/routes`. Without it no graph has a size.
  `:erase-deleted!` is for `api-v1.graphs/routes`. Without it the content of a deleted graph
  stays until it is erased in another way. `:rename!` is for
  `api-v1.users/routes`. Without it no page follows the name of a person."
  [datascript op-log config asset-store secure-store invitation-mailer & [optional]]
  (ring/ring-handler
    (make-router datascript op-log config asset-store secure-store invitation-mailer optional)
    (ring/create-default-handler
      {:not-found          (fn [{:keys [uri]}]
                             ;; Other addresses are not ours to answer.
                             (when (string/starts-with? uri "/api/v1/")
                               (problem/not-found (str "The API has no " uri "."))))
       :method-not-allowed (fn [{:keys [uri request-method]}]
                             (problem/problem 405 :method-not-allowed (str uri " has no " (string/upper-case (name request-method)) ".")))})))
