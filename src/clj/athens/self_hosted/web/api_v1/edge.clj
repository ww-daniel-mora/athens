(ns athens.self-hosted.web.api-v1.edge
  "Where the API meets the code: the names of its data, and its errors."
  (:require
    [athens.lib.wire.core                  :as wire]
    [athens.self-hosted.web.api-v1.problem :as problem]
    [clojure.tools.logging                 :as log]
    [reitit.coercion                       :as reitit-coercion]
    [reitit.coercion.malli                 :as malli])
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


(def coercion
  "Checks requests and answers against the schemas of the routes. A request with a name
  that its schema does not have is refused, however deep it is: a typing error would
  otherwise be left out without a word. From an answer such names are taken away."
  (letfn [(keeping-all
            [provider]
            (reify malli/TransformationProvider
              (-transformer
                [_ options]
                (malli/-transformer provider (assoc options :strip-extra-keys false)))))]
    (malli/create (-> malli/default-options
                      (assoc-in [:transformers :body :default] (keeping-all malli/default-transformer-provider))
                      (assoc-in [:transformers :body :formats "application/json"] (keeping-all malli/json-transformer-provider))
                      (assoc-in [:transformers :string :default] (keeping-all malli/string-transformer-provider))))))


(def refuse-unasked
  "Refuses a query or a body for a route that has no schema for it. Where there is a
  schema, `coercion` does this."
  {:name    ::refuse-unasked
   :compile (fn [{:keys [parameters]} _]
              (let [unasked (remove (comp (set (keys parameters)) key) {:query :query-params, :body :body-params})]
                (fn [handler]
                  (fn [request]
                    (let [sent (keep (fn [[_ sent]] (get request sent)) unasked)]
                      (cond
                        (every? #(and (coll? %) (empty? %)) sent)
                        (handler request)

                        (every? map? sent)
                        (assoc-in (problem/validation-failed "The request has a name that this route does not know. See `errors`.")
                                  [:body :errors] (zipmap (mapcat keys sent) (repeat ["disallowed key"])))

                        :else
                        (problem/validation-failed "This route does not take a body.")))))))})


(defn wrap-invalid
  "Answers a request that does not have the form that the route asks for, and says
  what is wrong with it."
  [handler]
  (fn [request]
    (try
      (handler request)
      (catch ExceptionInfo ex
        (case (:type (ex-data ex))
          ::reitit-coercion/request-coercion
          (assoc-in (problem/validation-failed "The request does not have the right form. See `errors`.")
                    [:body :errors] (:humanized (reitit-coercion/encode-error (ex-data ex))))

          ::reitit-coercion/response-coercion
          (do (log/error "An answer of the API does not have the form it promises:"
                         (:uri request) (pr-str (:humanized (reitit-coercion/encode-error (ex-data ex)))))
              (problem/problem 500 :internal-error "The server made an answer that it cannot send."))

          (throw ex))))))
