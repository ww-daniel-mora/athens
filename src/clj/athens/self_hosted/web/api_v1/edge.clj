(ns athens.self-hosted.web.api-v1.edge
  "Where the API meets the code: the names of its data, and its errors."
  (:require
    [athens.lib.wire.core                  :as wire]
    [athens.self-hosted.web.api-v1.problem :as problem]
    [clojure.tools.logging                 :as log]
    [reitit.coercion                       :as coercion])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn wrap-names
  "Gives the handler what was sent under the names of the code, and answers with
  public names. The schemas of the routes have public names, and so has the reference
  that is made from them."
  [handler]
  (fn [request]
    (let [{:keys [body] :as response} (handler (update request :parameters
                                                       #(merge % (update-vals (select-keys % [:body :query]) wire/internal))))]
      (cond-> response
        (coll? body) (assoc :body (wire/public body))))))


(defn wrap-unknown
  "Refuses a request with a name in its query or body that the route does not have.
  Without this a filter with a typing error would be left out without a word."
  [handler]
  (fn [{:keys [query-params body-params parameters] :as request}]
    (let [unknown (fn [sent taken]
                    (when (and (map? sent) (map? taken))
                      (remove (into #{} (map name) (keys taken)) (map name (keys sent)))))
          names   (concat (unknown query-params (:query parameters)) (unknown body-params (:body parameters)))]
      (if (seq names)
        (assoc-in (problem/validation-failed "The request has a name that this route does not know. See `errors`.")
                  [:body :errors] (into {} (map (fn [name] [name ["is not known here"]])) names))
        (handler request)))))


(defn wrap-invalid
  "Answers a request that does not have the form that the route asks for, and says
  what is wrong with it."
  [handler]
  (fn [request]
    (try
      (handler request)
      (catch ExceptionInfo ex
        (case (:type (ex-data ex))
          ::coercion/request-coercion
          (assoc-in (problem/validation-failed "The request does not have the right form. See `errors`.")
                    [:body :errors] (:humanized (coercion/encode-error (ex-data ex))))

          ::coercion/response-coercion
          (do (log/error "An answer of the API does not have the form it promises:"
                         (:uri request) (pr-str (:humanized (coercion/encode-error (ex-data ex)))))
              (problem/problem 500 :internal-error "The server made an answer that it cannot send."))

          (throw ex))))))
