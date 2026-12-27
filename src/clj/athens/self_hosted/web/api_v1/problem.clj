(ns athens.self-hosted.web.api-v1.problem
  "The errors of the API, in the form of RFC 9457 (docs/adr/0004). `type` names the
  kind of problem and is not an address to open."
  (:require
    [clojure.string :as str])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- urn
  [category]
  (str "urn:athens:problem:" (name category)))


(defn problem
  "The response for an error. `category` is a keyword for the kind of problem, and
  `detail` says what went wrong this time, for people."
  [status category detail]
  {:status status
   :body   {:type   (urn category)
            :title  (-> category name (str/replace #"-" " ") str/capitalize)
            :status status
            :detail detail}})


(defn not-found
  [detail]
  (problem 404 :not-found detail))


(defn validation-failed
  [detail]
  (problem 400 :validation-failed detail))


(defn unauthorized
  [detail]
  (problem 401 :unauthorized detail))


(defn forbidden
  [detail]
  (problem 403 :forbidden detail))


(defn wrap-unavailable
  "Answers 503 when Fluree does not answer. A change that was sent may be saved."
  [handler]
  (fn [request]
    (try
      (handler request)
      (catch ExceptionInfo ex
        (if (= :fluree/unanswered (:type (ex-data ex)))
          (problem 503 :unavailable (str (ex-message ex) ". A change may be made all the same. Send it again with the same id: it is made only once."))
          (throw ex))))))


(def secure-store-error-status
  "HTTP status per SecureStore :secure-store/error type (see secure_store.clj's
  fail!) - shared across every /api/v1 domain that calls into
  SecureStore, so each doesn't invent its own mapping. :not-active is
  401, not 403 - it means the account stopped being active in the window
  between wrap-actor's check and the SQL transaction (a session that just
  went stale), not a permissions decision about an otherwise-valid one."
  {:not-active             401
   :not-found              404
   :target-not-active      409
   :conflict               409
   :invite-unavailable     409
   :invite-email-mismatch  400
   :last-admin             409
   :self-target            409
   :wrong-invite-kind      400
   :admin-required         403})


(defn from-secure-store-exception
  "Converts a SecureStore domain exception (ex-data has :secure-store/error,
  set by secure_store.clj's private fail!) into an RFC 9457 problem
  response. Returns nil - not a response - for anything else, so callers
  rethrow unexpected/programming exceptions rather than silently
  answering them as expected domain errors (generalizes web/tokens.clj's
  original expected-error-response for every actor-authenticated /api/v1
  route, not just tokens)."
  [ex]
  (when-let [category (:secure-store/error (ex-data ex))]
    (problem (get secure-store-error-status category 400) category (ex-message ex))))
