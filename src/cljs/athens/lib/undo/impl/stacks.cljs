(ns athens.lib.undo.impl.stacks
  "The two bounded lists, stored under keys of the db map. Nothing outside
  athens.lib.undo.core may require this namespace."
  (:require
    [flatland.ordered.map :refer [ordered-map]]))


(def LIMIT 20)


(defn- sliding-assoc
  "Assoc k v into om, keeping it at max limit elements.
  Older elements are dropped.
  om should be an ordered map of size <= limit."
  [om limit k v]
  (let [om' (cond
              (contains? om k)      om
              (>= (count om) limit) (dissoc om (ffirst om))
              :else                 om)]
    (assoc om' k v)))


(defn reset
  [db]
  (assoc db
         ::undo (ordered-map)
         ::redo (ordered-map)))


(defn reset-redo
  [db]
  (assoc db ::redo (ordered-map)))


(defn count-undo
  [db]
  (count (::undo db)))


(defn push-undo
  [db k v]
  (update db ::undo sliding-assoc LIMIT k v))


(defn pop-undo
  [db]
  (when-some [[k v] (last (::undo db))]
    [v (update db ::undo dissoc k)]))


(defn count-redo
  [db]
  (count (::redo db)))


(defn push-redo
  [db k v]
  (update db ::redo sliding-assoc LIMIT k v))


(defn pop-redo
  [db]
  (when-some [[k v] (last (::redo db))]
    [v (update db ::redo dissoc k)]))


(defn forget
  [db k]
  (-> db
      (update ::undo dissoc k)
      (update ::redo dissoc k)))


(defn newest-undos
  "The last n values of the undo list, oldest first."
  [db n]
  (->> (::undo db)
       vals
       (take-last n)
       vec))
