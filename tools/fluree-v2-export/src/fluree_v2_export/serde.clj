(ns fluree-v2-export.serde
  (:require
    [fluree.db.serde.json :as json]
    [fluree.db.serde.protocol :as serde]))


(defn normalize-ecount
  "Fluree 2.0.3's remote JSON storage response keywordizes numeric ecount
  keys (for example, JSON key \"0\" becomes :0), while graphdb looks them up
  by integer collection id. Normalize only that map at the storage boundary."
  [ecount]
  (into {}
        (map (fn [[k v]]
               [(cond
                  (keyword? k) (parse-long (name k))
                  (string? k)  (parse-long k)
                  :else        k)
                v]))
        ecount))


(defrecord NormalizingJsonSerializer
  [delegate]

  serde/StorageSerializer

  (-serialize-block
    [_ block]
    (serde/-serialize-block delegate block))


  (-deserialize-block
    [_ block]
    (serde/-deserialize-block delegate block))


  (-serialize-db-root
    [_ db-root]
    (serde/-serialize-db-root delegate db-root))


  (-deserialize-db-root
    [_ db-root]
    (update (serde/-deserialize-db-root delegate db-root)
            :ecount normalize-ecount))


  (-serialize-branch
    [_ branch]
    (serde/-serialize-branch delegate branch))


  (-deserialize-branch
    [_ branch]
    (serde/-deserialize-branch delegate branch))


  (-serialize-leaf
    [_ leaf]
    (serde/-serialize-leaf delegate leaf))


  (-deserialize-leaf
    [_ leaf]
    (serde/-deserialize-leaf delegate leaf))


  (-serialize-garbage
    [_ garbage]
    (serde/-serialize-garbage delegate garbage))


  (-deserialize-garbage
    [_ garbage]
    (serde/-deserialize-garbage delegate garbage))


  (-serialize-db-pointer
    [_ pointer]
    (serde/-serialize-db-pointer delegate pointer))


  (-deserialize-db-pointer
    [_ pointer]
    (serde/-deserialize-db-pointer delegate pointer)))


(defn json-serde
  []
  (->NormalizingJsonSerializer (json/json-serde)))
