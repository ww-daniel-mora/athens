(ns athens.lib.undo.core
  "Undo and redo: two lists of edits inside a db map.

  An edit has an id and a value. The lists return the value unchanged, and the
  caller decides how to undo it. Each list holds 20 edits. When a list is full,
  a new edit replaces the oldest one.

  Each function changes only the list that it names. It works on a db without
  lists as if both lists are empty."
  (:require
    [flatland.ordered.map :refer [ordered-map]]))


(def ^:private LIMIT 20)

(def ^:private UNDO ::undo)

(def ^:private REDO ::redo)


(defn- sliding-assoc
  "Puts id into om, an ordered map. An id already there keeps its place and
  takes the new value. A new id goes last, and when the map already has LIMIT
  entries the first one is dropped."
  [om id value]
  (let [om' (cond
              (contains? om id)     om
              (>= (count om) LIMIT) (dissoc om (ffirst om))
              :else                 om)]
    (assoc om' id value)))


(defn- add
  "Adds an edit to the list stored under list-key in db."
  [db list-key id value]
  (assoc db list-key (sliding-assoc (or (get db list-key) (ordered-map)) id value)))


(defn- take-newest
  "Takes the newest edit off the list under list-key. Returns [value db], or nil."
  [db list-key]
  (when-some [[id value] (last (get db list-key))]
    [value (update db list-key dissoc id)]))


(defn- forget-from
  "Removes id from the list under list-key, if there is such a list."
  [db list-key id]
  (cond-> db
    (contains? db list-key) (update list-key dissoc id)))


(defn reset
  "Empties both lists. Returns the db."
  [db]
  (assoc db UNDO (ordered-map) REDO (ordered-map)))


(defn record-edit
  "Adds an edit to the undo list and empties the redo list. Use it for an edit
  that a person makes. When the undo list has an edit with this id,
  that edit gets the new value and keeps its place. Returns the db."
  [db id value]
  (-> db
      (assoc REDO (ordered-map))
      (add UNDO id value)))


(defn push-undo
  "Adds an edit to the undo list. When the undo list has an edit with this id,
  that edit gets the new value and keeps its place. Returns the db."
  [db id value]
  (add db UNDO id value))


(defn pop-undo
  "Removes the newest edit from the undo list. Returns `[value db]`, or nil when
  the list is empty."
  [db]
  (take-newest db UNDO))


(defn push-redo
  "Adds an edit to the redo list. When the redo list has an edit with this id,
  that edit gets the new value and keeps its place. Returns the db."
  [db id value]
  (add db REDO id value))


(defn pop-redo
  "Removes the newest edit from the redo list. Returns `[value db]`, or nil when
  the list is empty."
  [db]
  (take-newest db REDO))


(defn count-undo
  "Returns the number of edits in the undo list."
  [db]
  (count (get db UNDO)))


(defn count-redo
  "Returns the number of edits in the redo list."
  [db]
  (count (get db REDO)))


(defn forget-edit
  "Removes the edit with this id from both lists. Changes nothing when neither
  list has it. Returns the db."
  [db id]
  (-> db
      (forget-from UNDO id)
      (forget-from REDO id)))


(defn update-edit
  "Gives the edit with this id the value `value`, in each list that has it, and leaves
  it where it is. Changes nothing when neither list has it. Returns the db."
  [db id value]
  (reduce (fn [db list-key]
            (cond-> db
              (contains? (get db list-key) id) (assoc-in [list-key id] value)))
          db
          [UNDO REDO]))


(defn recent-undos
  "Returns the values of the newest n edits in the undo list, oldest first.
  Returns an empty vector when the list is empty."
  [db n]
  (->> (get db UNDO)
       vals
       (take-last n)
       vec))
