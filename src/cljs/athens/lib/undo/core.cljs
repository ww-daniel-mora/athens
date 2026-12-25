(ns athens.lib.undo.core
  "Undo and redo, as two bounded lists of edits kept in a db map.

  An edit is an id and a value. The value is opaque: it is remembered and
  handed back unchanged, so the caller decides what undoing it means. Each
  list keeps its newest 20 entries and drops the oldest. Nothing here builds
  or applies an edit; that is the caller's job.

  This namespace is all that other code may use; `impl` can change at any time."
  (:require
    [athens.lib.undo.impl.stacks :as stacks]))


(defn reset
  "Empties both lists, so there is nothing to undo or redo. Returns the db."
  [db]
  (stacks/reset db))


(defn record-edit
  "Remembers an edit as the newest thing to undo, and forgets everything that
  was undone, since an edit made after an undo cannot be redone. Returns the db."
  [db id value]
  (-> db
      stacks/reset-redo
      (stacks/push-undo id value)))


(defn push-undo
  "Remembers an edit as the newest thing to undo, and leaves the redo list as
  it is. An id already in the undo list has its value replaced, not a second
  entry. Returns the db."
  [db id value]
  (stacks/push-undo db id value))


(defn pop-undo
  "Takes the newest edit off the undo list. Returns [value db], the value as it
  was remembered, or nil when there is nothing to undo."
  [db]
  (stacks/pop-undo db))


(defn push-redo
  "Remembers an edit as the newest thing to redo. Returns the db."
  [db id value]
  (stacks/push-redo db id value))


(defn pop-redo
  "Takes the newest edit off the redo list. Returns [value db], the value as it
  was remembered, or nil when there is nothing to redo."
  [db]
  (stacks/pop-redo db))


(defn count-undo
  "How many edits can be undone."
  [db]
  (stacks/count-undo db))


(defn count-redo
  "How many edits can be redone."
  [db]
  (stacks/count-redo db))


(defn forget-edit
  "Removes an edit by its id from both lists, for an edit the server refused.
  An id that is not there changes nothing. Returns the db."
  [db id]
  (stacks/forget db id))


(defn recent-undos
  "The newest n values that can be undone, oldest first, each as it was
  remembered. Empty when there is nothing to undo. For diagnostics."
  [db n]
  (stacks/newest-undos db n))
