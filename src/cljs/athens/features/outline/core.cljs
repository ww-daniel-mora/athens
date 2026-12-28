(ns athens.features.outline.core
  "Blocks in their tree: how they are drawn, folded, selected, dragged and moved, and
  the menu of a block.

  A `uid` here is the one that the editor of the block goes by, so inside an embed it
  is the uid of `athens.lib.embeds.core/inside`.

  Events that are called by name:

  - `[:selection/set-items uids]`, `[:selection/add-item uid at]` and
    `[:selection/clear]`: select these blocks in this order, one more at `:first` or
    `:last`, or none. The subscription `:selection/items` lists the selected blocks.
  - `[:selected/up uids]` and `[:selected/down uids]`: grow or shrink a selection
    by one block.
  - `[:up uid index]` and `[:down uid index]`: put the cursor in the block before or
    after `uid`, at `index` of its text.
  - `[:block/open {:block-uid uid :open? open?}]`: opens or closes a block.
  - `[:block/move {:source-uid :target-uid :target-rel :local-string}]`: moves a
    block to `:target-rel` of another. `:local-string` is its text, when what is
    typed is not saved yet.
  - `[:mouse-down/set]` and `[:mouse-down/unset]`: say whether the mouse button is
    held, for selecting by dragging."
  (:require
    [athens.features.outline.impl.events           :as events]
    [athens.features.outline.impl.menu             :as menu]
    [athens.features.outline.impl.selection-events :as selection-events]
    [athens.features.outline.impl.selection-subs   :as selection-subs]
    [athens.features.outline.impl.tree             :as tree-view]
    [re-frame.core                                 :as rf]))


(def tree
  "Draws a block with everything under it: `[:f> tree block]`. `block` is a block as
  `athens.features.graph.core` gives it.

  Pages and embeds pass two more arguments, `[:f> tree block shown opts]`:

  - `shown`: a map with `:linked-ref`, true in a list of references. There the
    block keeps its own open state, apart from the one in the graph.
    `:initial-open` says whether it starts open, and `:parent-uids` is the set of
    blocks under it that start open. `:linked-ref-uid` is the block that refers.
    Optional, default `{:linked-ref false}`.
  - `opts`: `{:block-embed? true}` for a block in an embed or a list of references.
    Optional."
  tree-view/block-el)


(defn reference
  "Draws a block that refers to something, with the path to it, in a list of
  references: `[reference block]`."
  [block]
  [tree-view/ref-comp tree-view/block-el block])


(defn selected
  "Returns the selected blocks in the app state `app-db`, in the order of the
  selection. Growing a selection keeps the order of the page. It is empty or nil
  when no block is selected."
  [app-db]
  (selection-subs/items-value app-db))


(defn delete-selected!
  "Deletes the selected blocks with everything under them, in one step to undo, and
  selects nothing. The deletion is in the event queue when this returns."
  []
  (rf/dispatch [::selection-events/delete]))


(defn clear-selection!
  "Selects nothing. The change is in the event queue when this returns."
  []
  (rf/dispatch [:selection/clear]))


(defn indent!
  "Moves the blocks `uids` one level in, under the block before the first one. Does
  nothing when they do not have one parent, or the first has no block before it
  under that parent. The move is not made yet when this returns."
  [uids]
  (rf/dispatch [::events/indent-multi {:uids uids}]))


(defn unindent!
  "Moves the blocks `uids` one level out, after their parent. Does nothing when they
  do not have one parent, or the parent is a page, the block that is zoomed in on, or
  the block that an embed shows. The move is not made yet when this returns."
  [uids]
  (rf/dispatch [::events/unindent-multi {:uids uids}]))


(defn add-menu-items!
  "Adds entries to the menu of a block. A feature adds its entries when it loads, so
  something in the app has to require it.

  An entry is a map:

  - `:id`: its name. An entry with the same id replaces it.
  - `:items`: a function that returns what to draw in the menu, or nil when the entry
    does not apply. It gets a map with the `:uid` of the block, and `:several?`, true
    when more than one block is selected.
  - `:place`: `:open` for right after \"Open in right sidebar\". Without it, the items
    come after the entries that copy and before \"Add comment\". Optional.
  - `:rank`: the order among entries in one place, lowest first, and then by `:id`.
    Optional, default 0."
  [entry]
  (menu/add! entry))
