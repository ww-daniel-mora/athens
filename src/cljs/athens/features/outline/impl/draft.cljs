(ns ^:no-doc athens.features.outline.impl.draft
  "What the editor of a block holds when its block changes in the graph.")


(defn graph-changed
  "The state of an editor after its block became `string` in the graph.

  An editor without unsaved text takes the change. One with unsaved text keeps it,
  and its next save wins. The state is a map:

  - `:draft`: the text in the editor.
  - `:drawn`: the text of the block when it was last drawn.
  - `:sent`: the text that this editor saved since then, or nil. Someone else's
    change can arrive before the save was drawn, and only the later one is then
    seen. After a change is drawn there is none: the same text typed again is a new
    edit."
  [{:keys [draft drawn sent]} string]
  (let [saved? (or (= draft drawn)
                   (and (some? sent) (= draft sent)))]
    {:draft (if saved? string draft)
     :drawn string
     :sent  nil}))
