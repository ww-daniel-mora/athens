(ns athens.self-hosted.web.api-v1.actor
  "The middleware of /api/v1 that says who sent a request and what they may use - see
  docs/adr/0003-unified-api-v1-root-with-dual-authentication.md. Every route asks
  `athens.features.sign-in.core/caller`, on every request, not a copy of its own."
  (:require
    [athens.features.graph-access.core     :as graph-access]
    [athens.features.sign-in.core          :as sign-in]
    [athens.lib.problem.core               :as problem]
    [athens.self-hosted.components.metrics :as metrics]
    [athens.self-hosted.web.api-v1.schema  :as v1-schema]))


(defn wrap-actor
  "401s outright if no credential resolves - no anonymous fallthrough.
  Attaches the account under :actor. What a token may do is `:access`, for
  `wrap-access`. A session has none, as it may do all that the account may."
  [handler store read-access-token]
  (fn [request]
    (let [path (if (sign-in/bearer-token request) "pat" "session")]
      (if-let [account (sign-in/caller store read-access-token request)]
        (do (metrics/inc! :athens/auth-outcomes-total {:path path :outcome "success"})
            (handler (assoc request :actor (dissoc account :token/access) :access (:token/access account))))
        (do (metrics/inc! :athens/auth-outcomes-total {:path path :outcome "failure"})
            (problem/unauthorized "A valid session or Bearer token is required."))))))


(def of-account
  "Route data for what is about an account or about all of Athens. Every other route is
  about a graph, and needs someone who is in it."
  {:of-account true})


(defn- at-most
  "What a token may do in a graph where the agents of its person may do `allowed`."
  [allowed access]
  (if (= :write allowed access) :write :read))


(def wrap-graph
  "Refuses whoever is not in the graph, and a token when its person lets no agents into it.
  The answer is the one for a graph that is not there. A token can then do no more here than
  that person said."
  {:name    ::wrap-graph
   :compile (fn [{:keys [of-account]} _]
              (when-not of-account
                (fn [handler store graph]
                  (fn [{:keys [actor access] :as request}]
                    (let [allowed (graph-access/agent-access store graph (:user/uid actor))]
                      (if (or (nil? allowed) (and access (= :none allowed)))
                        (problem/not-found "There is no such graph.")
                        (handler (cond-> request access (update :access (partial at-most allowed))))))))))})


(def session-only
  "Route data for what no token may do."
  {:access    :session
   :openapi   {:security [{:session []}]}
   :responses (v1-schema/problems 403)})


(def wrap-access
  "Refuses a token that may not use a route. The `:access` of a route is `:read`,
  `:write`, or `:session` for no token at all, which is also what a route without
  `:access` has."
  {:name    ::wrap-access
   :compile (fn [{needed :access} _]
              (let [enough (case needed
                             :read  #{:read :write}
                             :write #{:write}
                             (nil :session) #{})]
                (fn [handler]
                  (fn [{:keys [access] :as request}]
                    (cond
                      (or (nil? access) (enough access)) (handler request)
                      (= :write needed) (problem/forbidden "This token can only read here.")
                      :else             (problem/forbidden "A token cannot do this. Sign in to Athens instead."))))))})
