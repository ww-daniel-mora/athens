(ns ^:no-doc athens.features.meaning.impl.service
  "Asks a service for the vectors of texts. Texts that mean the same get vectors that are
  close to each other."
  (:require
    [athens.lib.ai-service.core :as ai-service]))


(defn- unit
  "The vector with length 1, so that comparing two is one multiplication. Services
  that shorten vectors do not all do this."
  [numbers]
  (let [length (Math/sqrt (transduce (map #(* % %)) + 0.0 numbers))]
    (when-not (and (pos? length) (Double/isFinite length))
      (throw (ex-info "The embedding service gave a vector without a direction" {:type :meaning/no-direction})))
    (mapv #(float (/ % length)) numbers)))


(defn- check
  "The vectors in an answer, in the order of the texts."
  [answer n dimensions]
  (let [vectors (mapv :embedding (sort-by :index (:data answer)))]
    (when-not (and (= n (count vectors)) (every? #(and (seq %) (every? number? %)) vectors))
      (throw (ex-info "The embedding service gave an answer of another form" {:type :ai-service/unanswered})))
    (when-not (every? #(= (or dimensions (count (first vectors))) (count %)) vectors)
      (throw (ex-info (str "The embedding service gives " (count (first vectors)) " dimensions, and the settings ask for " dimensions)
                      {:type :meaning/other-dimensions})))
    vectors))


(defn vectors
  "The vector of each of the `texts`, in their order, each with `prefix` before it."
  [{:keys [service dimensions]} prefix texts]
  (mapv unit
        (check (ai-service/ask! service "/embeddings"
                                (cond-> {:input (mapv #(str prefix %) texts)}
                                  dimensions (assoc :dimensions dimensions)))
               (count texts)
               dimensions)))
