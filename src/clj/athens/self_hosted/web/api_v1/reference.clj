(ns athens.self-hosted.web.api-v1.reference
  "The reference of the API, in the form of OpenAPI. It is made from the routes."
  (:require
    [clojure.string :as string]
    [jsonista.core  :as json]
    [reitit.openapi :as openapi]))


(def ^:private introduction
  "Everything that Athens can do with a graph, for any program.

**Signing in.** Make a token in Athens, under Settings, API access, and send it with each request: `Authorization: Bearer athens_pat_...`. A page in the browser can use the session cookie instead. Requests with the cookie that change something need the header `X-Requested-With: XMLHttpRequest`.

**Lists.** Every list answers `{\"data\": [...], \"meta\": {\"nextCursor\": \"...\"}}`. Ask again with `cursor` set to `nextCursor` for what follows, until it is null. A cursor is only good for the list that it came from. Do not take it apart.

**Things.** Everything else answers the thing itself. What is made answers 201, and what is removed 204 without a body.

**Changes.** All changes to pages and blocks are operations, sent to `/ops`.

**Errors.** Every error is a `Problem`. Decide by its `status` and `type`, and show its `detail`.

**Names and times.** Names are in camelCase. Times are text like `2026-01-31T12:00:00Z`.")


(def ^:private top
  {:info       {:title "Athens" :version "1" :description introduction :license {:name "EPL-1.0" :identifier "EPL-1.0"}}
   :servers    [{:url "/" :description "Your Athens"}]
   :security   [{:token []} {:session []}]
   :components {:securitySchemes {:token   {:type "http" :scheme "bearer" :description "A token from Settings, API access, or an access token of the OIDC provider."}
                                  :session {:type "apiKey" :in "cookie" :name "ring-session" :description "Of a page in the browser."}}}
   :tags       [{:name "Graph" :description "Pages, blocks and their history."}
                {:name "Files" :description "Pictures and other files."}
                {:name "Dictation" :description "Speech as text."}
                {:name "Links" :description "Pages that a text could link to."}
                {:name "Writing" :description "Texts, made better or shorter."}
                {:name "Graphs" :description "Which graphs there are. Each has its own people, and the routes for its content under its own address."}
                {:name "People" :description "Who uses this Athens."}
                {:name "Signing in" :description "Sessions and tokens."}
                {:name "Server" :description "This Athens itself. Mostly for an admin."}]})


(def ^:private done
  {200 "What was asked for."
   201 "Made."
   204 "Done. There is no body."})


(defn- complete
  "The operation with a description for each response, which OpenAPI asks for."
  [operation]
  (update operation :responses
          #(into {} (map (fn [[status response]] [status (merge {:description (done status "")} response)])) %)))


(def handler
  (let [generate (openapi/create-openapi-handler)]
    (fn [request]
      (update (generate request) :body
              (fn [document]
                (-> (merge-with merge (dissoc document :x-id) (select-keys top [:components]))
                    (merge (dissoc top :components))
                    (update :paths update-vals #(update-vals % complete))))))))


(def ^:private mapper
  (json/object-mapper {:pretty true :order-by-keys true}))


(defn text
  "The reference as it is kept in the repository, in a fixed order so that a change of
  the API is a small change of the text. `routes` is the handler of the API."
  [routes]
  (str (string/trim-newline (json/write-value-as-string (:body (routes {:request-method :get :uri "/api/v1/openapi.json" :headers {}})) mapper))
       "\n"))
