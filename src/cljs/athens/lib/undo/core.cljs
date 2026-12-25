(ns athens.lib.undo.core
  "Undo and redo, as two bounded lists of edits kept in a db map.

  An edit is an id and a value. The value is opaque: it is remembered and
  handed back unchanged, so the caller decides what undoing it means. Each
  list keeps its newest 20 entries and drops the oldest. Nothing here builds
  or applies an edit; that is the caller's job.

  Newest means added last. Adding an id that is already in a list replaces its
  value and keeps its place, so it is not newest then, and the list does not
  grow. A db that was never reset works like one that was.

  A function changes only the list its docstring names, and nothing else in the db.

  This namespace is all that other code may use; the helpers below are private."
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
  "Empties both lists, so there is nothing to undo or redo. Returns the db."
  [db]
  (assoc db UNDO (ordered-map) REDO (ordered-map)))


(defn record-edit
  "Remembers an edit as the newest thing to undo, and forgets everything that
  was undone, since an edit made after an undo cannot be redone. An id already
  in the undo list keeps its place and takes the new value. Each list keeps at
  most 20 entries. Returns the db."
  [db id value]
  (-> db
      (assoc REDO (ordered-map))
      (add UNDO id value)))


(defn push-undo
  "Remembers an edit as the newest thing to undo, and leaves the redo list as it
  is. An id already in the undo list keeps its place and takes the new value.
  Each list keeps at most 20 entries. Returns the db."
  [db id value]
  (add db UNDO id value))


(defn pop-undo
  "Takes the newest edit off the undo list. Returns [value db], the value as it
  was remembered, or nil when there is nothing to undo."
  [db]
  (take-newest db UNDO))


(defn push-redo
  "Remembers an edit as the newest thing to redo. An id already in the redo list
  keeps its place and takes the new value. Each list keeps at most 20 entries.
  Returns the db."
  [db id value]
  (add db REDO id value))


(defn pop-redo
  "Takes the newest edit off the redo list. Returns [value db], the value as it
  was remembered, or nil when there is nothing to redo."
  [db]
  (take-newest db REDO))


(defn count-undo
  "How many edits can be undone."
  [db]
  (count (get db UNDO)))


(defn count-redo
  "How many edits can be redone."
  [db]
  (count (get db REDO)))


(defn forget-edit
  "Removes an edit by its id from both lists, for an edit the server refused. An
  id in only one list leaves the other list alone, and an id in neither changes
  nothing. Returns the db."
  [db id]
  (-> db
      (forget-from UNDO id)
      (forget-from REDO id)))


(defn recent-undos
  "The newest n values that can be undone, oldest first, each as it was
  remembered. Empty when there is nothing to undo. For diagnostics."
  [db n]
  (->> (get db UNDO)
       vals
       (take-last n)
       vec))
