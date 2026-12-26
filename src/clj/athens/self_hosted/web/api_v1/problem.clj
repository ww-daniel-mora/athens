(ns athens.self-hosted.web.api-v1.problem
  "RFC 9457 Problem Details for /api/v1 error responses - see
  docs/adr/0004-rfc9457-problem-details-for-api-errors.md. The verdict
  on an op keeps its own :event/status/:reject/reason shape (docs/adr/0002), shared
  with the WebSocket protocol. Without a verdict, /ops answers a problem too.

  `type` is a stable, URI-shaped identifier, not a dereferenced link - no
  GET /api/v1/errors/{type} page exists or is planned (RFC 9457 makes this
  optional: 'SHOULD, when dereferenced', undefined defaults to
  about:blank). A URN (urn:athens:problem:<category>), not an https://
  URL, is used deliberately: a URN never implies dereferenceability the
  way an https:// URL would, so this stays honest about not hosting
  anything at that address."
  (:require
    [clojure.string :as str])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- urn
  [category]
  (str "urn:athens:problem:" (name category)))


(def titles
  "Human summary per category - shared so every call site with the same
  category gets the same title, not independently-worded variants."
  {:not-found            "Not Found"
   :validation-failed    "Validation Failed"
   :unauthorized         "Unauthorized"
   :forbidden            "Forbidden"
   :conflict             "Conflict"
   :too-many-requests    "Too Many Requests"
   :unavailable          "Service Unavailable"
   :internal-error       "Internal Error"})


(defn problem
  "Builds an RFC 9457 response: {:status s :body {:type :title :status
  :detail [:instance]}}. `category` is a keyword (:not-found,
  :validation-failed, :unauthorized, :forbidden, :conflict, :unavailable,
  :internal-error, or a route-specific one - any keyword works, the
  registry above just supplies a shared title for the common ones).
  `detail` is the human explanation of this specific occurrence - required,
  since a bare category/title pair repeats the status code with no added
  information. `instance` is optional - most /api/v1 errors don't need a
  per-occurrence reference."
  ([status category detail]
   (problem status category detail nil))
  ([status category detail instance]
   {:status status
    :body   (cond-> {:type   (urn category)
                     :title  (or (get titles category)
                                 (-> category name (str/replace #"-" " ") str/capitalize))
                     :status status
                     :detail detail}
              instance (assoc :instance instance))}))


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
          (problem 503 :unavailable (str (ex-message ex) ". A change may be saved all the same: look before you send it again."))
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
