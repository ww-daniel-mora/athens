(ns athens.self-hosted.web.errors
  "What the server does with an error that no handler expected."
  (:require
    [athens.self-hosted.web.api-v1.problem :as problem]
    [clojure.tools.logging                 :as log]))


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
