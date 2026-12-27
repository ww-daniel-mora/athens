(ns ^:no-doc athens.features.graph.impl.groups
  "Blocks listed by the page they are on. The caller gives the database."
  (:require
    [athens.common-db :as common-db]
    [athens.db        :as db]
    [datascript.core  :as d]))


(defn- ancestors-of
  "What the block is inside of, from the page down."
  [database id]
  (when (d/entity database id)
    (db/shape-parent-query (common-db/pull database db/parents-pattern id))))


(defn by-page
  "`[title blocks]` for each page that one of `ids` is on, in no set order. Each block
  has its `:block/parents`. Returns nil when `ids` is empty."
  [database ids]
  (->> ids
       (map (fn [id]
              (assoc (common-db/get-block database id) :block/parents (ancestors-of database id))))
       (group-by #(-> % :block/parents first :node/title))
       (map vec)
       reverse
       seq))
