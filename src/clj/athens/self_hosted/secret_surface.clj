(ns athens.self-hosted.secret-surface
  "Fails closed when credential/account-shaped fields enter the graph schema
  or graph operation arguments without explicit review. SecureStore fields are
  intentionally outside this scan; this guard protects the Fluree/DataScript
  event surface from regaining account or secret state."
  (:require
    [athens.common-db                  :as common-db]
    [athens.common-events.graph.schema :as graph-schema]
    [clojure.edn                       :as edn]
    [clojure.pprint                    :as pprint]
    [malli.core                        :as m]))


(def registry-file "SECRET_SURFACE.edn")


(def credential-field-pattern
  #"(?i)password|secret|token|credential|email|oidc|invite|auth|role|status")


(defn- credential-shaped?
  [field]
  (boolean (re-find credential-field-pattern (name field))))


(defn- graph-schema-fields
  []
  (for [field (->> [common-db/v1-schema common-db/v2-schema common-db/v3-schema
                    common-db/v4-schema common-db/v5-schema common-db/v6-schema
                    common-db/v7-schema]
                   (apply merge)
                   keys)
        :when (credential-shaped? field)]
    {:surface :graph-schema :field field}))


(defn- op-args-fields
  [op-type merged-schema]
  (when-let [op-args (and (sequential? merged-schema)
                          (some #(and (vector? %) (= :op/args (first %)) %)
                                merged-schema))]
    (for [entry (rest (second op-args))
          :let [field (first entry)]
          :when (credential-shaped? field)]
      {:surface :graph-op :op op-type :field field})))


(defn- graph-op-fields
  []
  (let [whole-form (m/form (m/schema graph-schema/atomic-op))
        registry   (get-in whole-form [1 :registry])
        multi      (->> registry vals (some #(and (vector? %) (= :multi (first %)) %)))]
    (mapcat (fn [[op-type merged-schema]] (op-args-fields op-type merged-schema))
            (drop 2 multi))))


(defn scan
  []
  (->> (concat (graph-schema-fields) (graph-op-fields))
       (sort-by (juxt :surface :op :field))
       vec))


(defn load-registry
  []
  (-> registry-file slurp edn/read-string))


(defn- entry-key
  [{:keys [surface op field]}]
  [surface op field])


(defn diff
  []
  (let [found      (into #{} (map entry-key) (scan))
        registered (into #{} (map entry-key) (load-registry))]
    {:undocumented (remove #(registered (entry-key %)) (scan))
     :stale        (remove #(found (entry-key %)) (load-registry))}))


(defn invalid-classifications
  []
  (filter #(or (not= :non-secret (:classification %))
               (not (string? (:justification %)))
               (empty? (:justification %)))
          (load-registry)))


(defn -main
  [& _]
  (let [{:keys [undocumented stale]} (diff)
        invalid (invalid-classifications)]
    (doseq [entry (scan)]
      (println entry))
    (when (seq undocumented)
      (println "Undocumented credential-shaped graph fields:")
      (pprint/pprint undocumented))
    (when (seq stale)
      (println "Stale SECRET_SURFACE.edn entries:")
      (pprint/pprint stale))
    (when (seq invalid)
      (println "Invalid SECRET_SURFACE.edn classifications:")
      (pprint/pprint invalid))
    (if (or (seq undocumented) (seq stale) (seq invalid))
      (do (println "FAIL") (System/exit 1))
      (println "PASS - the graph contains no unreviewed credential-shaped fields."))))
