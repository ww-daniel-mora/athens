(ns athens.self-hosted.web.errors
  "What the server does with errors: which answer of `athens.lib.problem.core` a
  caller gets when Fluree is silent, when a brick refuses,
  and when a handler fails in a way that nothing expected."
  (:require
    [athens.lib.logging.core :as log]
    [athens.lib.problem.core :as problem])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- without-data
  "The same error, for the log. The data of an error can hold the request, with its
  token or cookie and what the user wrote, and a logger prints the data too."
  [^Throwable ex]
  (doto (RuntimeException. (str (.getName (class ex)) " " (or (:type (ex-data ex)) "")))
    (.setStackTrace (.getStackTrace ex))))


(defn wrap-errors
  "Has to be around all that can fail, also the reading of the body. `as-json` makes
  the text of a body."
  [handler as-json]
  (fn [{:keys [request-method uri] :as request}]
    (try
      (handler request)
      (catch Throwable ex
        (-> (if (= :muuntaja/decode (:type (ex-data ex)))
              (problem/validation-failed "The body is not JSON that can be read.")
              (do (log/error (without-data ex) "No answer for" request-method uri)
                  (problem/problem 500 :internal-error "The server could not answer this. Its log says more.")))
            (assoc :headers {"Content-Type" "application/json; charset=utf-8"})
            (update :body as-json))))))


(defn wrap-unavailable
  "Answers 503 when Fluree does not answer, and a change that was sent may be saved. Also
  when the OIDC provider does not answer, and nothing was done. Answers 404 for a graph
  that was deleted while the request was on its way."
  [handler]
  (fn [request]
    (try
      (handler request)
      (catch ExceptionInfo ex
        (case (:type (ex-data ex))
          :fluree/unanswered (problem/problem 503 :unavailable (str (ex-message ex) ". A change may be made all the same. Send it again with the same id: it is made only once."))
          :graphs/erased     (problem/not-found "There is no such graph.")
          :oidc/unanswered   (problem/problem 503 :unavailable (str (ex-message ex) ", so your token could not be checked."))
          (throw ex))))))


(def ^:private refusal-status
  "The status for each kind of refusal that is not 400. Every route uses these.
  `:not-active` is 401 because the account stopped being active during the
  request, so the session is no longer valid. It is not about permission."
  {:not-active             401
   :not-found              404
   :target-not-active      409
   :conflict               409
   :name-of-provider       409
   :invite-unavailable     409
   :invite-email-mismatch  400
   :last-admin             409
   :self-target            409
   :wrong-invite-kind      400
   :admin-required         403
   :owner-required         403
   :no-account             409
   :in-graph               409
   :not-in-graph           409
   :last-owner             409
   :in-group               409
   :group-not-in-graph     409
   :not-in-group           403
   :admin-by-group         409
   :first-graph            409
   :has-owner              409
   :delivery-failed        503})


(defn from-refusal
  "Returns the answer for a refusal, an exception with its kind at `:refused` in its data.
  The status is 400 for a kind that has none of its own. Returns nil for any other
  exception, so that the caller throws it again."
  [ex]
  (when-let [kind (:refused (ex-data ex))]
    (problem/problem (get refusal-status kind 400) kind (ex-message ex))))
