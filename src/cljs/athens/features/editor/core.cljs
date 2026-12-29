(ns athens.features.editor.core
  "The editor of a text: the field that is typed in, its keys and menus, and the
  edits that move it.

  The `uid` that a function takes is the one that the editor goes by, so inside an
  embed the uid of `athens.lib.embeds.core/inside`.

  A key can follow a command before a frame passes. `enter!`, `split!`,
  `add-child!`, `edit!` and `move!` with `:indent` or `:unindent` apply their edit,
  render, and move focus and caret before they return. When the blocks that an edit
  reads are not here yet, the edit is made once they are, and only if the editor
  still has the same block and text. Call these from DOM event handlers only, never
  from a re-frame handler. A key's handler also cancels the key: the browser would
  apply it to the new editor.

  Events that are called by name:

  - `[:editing/uid uid index]`: puts the cursor in the editor of `uid`, or leaves
    the editor when `uid` is nil. `index` is a place in the text or `:end`.
  - `[:editing/first-child uid]` and `[:editing/last-child uid]`: the cursor goes
    to the first or last block under `uid`.
  - `[:editing/page-opened page-uid]`: a page has opened, nil for one without
    blocks. The cursor goes to its first block, unless the page is to be read.
  - `[:editing/page-made uid]`: someone has made a page, whose first block is
    `uid`. It opens for typing.
  - `[:editing/block-opened uid]`: a block appeared after its page opened, or
    beside it.
  - `[:editing/draw]`: draws the changes of the graph at once.

  An event that makes the block with the cursor moves focus to it with the effect
  `{:editing/focus [uid]}`.

  `:undo` and `:redo` are events of `athens.events`. The subscription
  `:editing/uid` is the uid with the cursor, and `[:editing/is-editing uid]` checks
  for one."
  (:require
    [athens.features.editor.impl.editing              :as editing]
    [athens.features.editor.impl.events]
    [athens.features.editor.impl.field                :as field-view]
    [athens.features.editor.impl.keydown              :as keydown]
    [athens.features.editor.impl.slash-commands       :as slash-commands]
    [re-frame.core                                    :as rf]))


;; The editor on screen

(def field
  "Draws the editor of a text: `[field block hooks]`. `block` has a `:block/uid`.
  `hooks` says where the text is read and saved, and what each special key does.

  - `:read-value`: an atom with the text.
  - `:update-fn`: gets the text after each change.
  - `:save-fn`: saves it, when the editor loses focus.
  - `:show-edit?`: an atom. While true the `textarea` is there without the cursor.

  These are optional. Each handler takes the place of what the key does by itself:
  `:enter-handler`, `:cmd-enter-handler`, `:backspace-handler` and
  `:delete-handler` get the uid and then the text (Backspace) or the key as from
  `athens.lib.text-field.core/key-down`. `:tab-handler` gets the key, `:esc-handler` the event and the uid.
  Also optional: `:element` (an atom that holds the `textarea`), `:placeholder`,
  `:style`, `:aria-label`, `:enter-key-hint`,
  `:cancellable?` (Escape gives the change up) and `:default-verbatim-paste?`
  (pasted text is not turned into blocks)."
  field-view/block-editor)


;; Moving and editing

(def edit!
  "Puts the cursor in the editor of the block or page `uid`, at `index` when given."
  editing/edit!)


(def enter!
  "Does what Enter does in the block `uid`: the next key lands in the new block, or
  in the block that moved out. `key-down` is the key, as from
  `athens.lib.text-field.core/key-down`."
  editing/enter!)


(def split!
  "Splits `:value` at `:index` into the block `:uid` and a new one at `:relation`
  to it, such as `:after` or `:first`. The next key lands in the new block."
  editing/split-block!)


(def add-child!
  "Gives the block or page `uid` an empty first child. The next key lands in it."
  editing/add-child!)


(def save-typed!
  "Saves the text that is typed in the focused editor and not saved yet. Returns
  `:saved` or `:refused`, or nil when there is none."
  editing/save-typed!)


(defn move!
  "`how` is `:indent`, `:unindent`, `:undo` or `:redo`.

  `:indent` and `:unindent` press Tab in `textarea`, so the block moves one level
  and keeps the cursor, and an editor with its own Tab does that instead.

  `:undo` first saves what is typed and not saved yet, which makes that the edit
  to undo. The undo and `:redo` are in the event queue when this returns. They
  need no `textarea`."
  ([how]
   (move! how nil))
  ([how textarea]
   (case how
     :indent   (keydown/press-key! textarea "Tab" 9 false)
     :unindent (keydown/press-key! textarea "Tab" 9 true)
     :undo     (editing/undo!)
     :redo     (rf/dispatch [:redo]))))


(def can-undo?
  "Checks whether `:undo` would undo something, in the app state `app-db` and with
  the text `string` in the editor of `uid`."
  editing/can-undo?)


(def can-leave?
  "Checks whether a block can move out of `parent`, a map with `:block/uid` and,
  for a page, `:node/title`. Not out of a page, the zoomed block
  `context-root-uid`, or the block that the embed around `element` shows."
  editing/can-leave?)


(def indent-target
  "Where indenting the block `uid` would move it, as `{:block/uid :relation}`, or
  nil when it cannot be indented."
  editing/indent-target)


(def unindent-parent
  "The parent that the block `:uid` would move out of, or nil when `can-leave?` says
  no. Takes `:uid`, `:element` and `:context-root-uid`."
  editing/unindent-parent)


;; Blocks without a text to empty, such as a query or a typed block

(def can-delete?
  "Checks whether nothing but properties is under the block `uid`. False when that
  is not known yet."
  editing/can-delete?)


(def delete-block!
  "Removes the block `uid` if `can-delete?`. `op-type` names the cause in the op
  log. Returns true when it removed the block, else nil."
  editing/delete-block!)


(def delete-block-via-backspace!
  "Like `delete-block!`, and then puts the cursor in the block before it."
  editing/delete-block-via-backspace!)


(def put-by-athens?
  "Checks whether the cursor is in the block `uid` only because its page opened.
  Not any more once someone clicks in a block or presses a key in it."
  editing/put-by-athens?)


;; Keys from buttons

(def leave!
  "Closes the open menu of the editor of `uid`, and then leaves the editor as
  Escape does. An editor whose Escape drops the change only loses focus. Does
  nothing more when the editor is not on screen."
  keydown/leave!)


(def type-char!
  "Types one character into the focused `textarea`: `(type-char! textarea char
  key-code)`. Brackets get their pair and menus open."
  keydown/type-char!)


;; The "/" menu

(def add-command!
  "Adds an entry to the \"/\" menu. A feature adds its entries when it loads, so
  something in the app has to require it.

  A command is a map:

  - `:id`: its name. A command with the same id replaces it.
  - `:entries`: a function of the state of the app that returns the entries to show
    now, none when the command does not apply. An entry is a map with `:caption`,
    `:icon` and optionally `:section`, the label over it.
  - `:run!`: what a picked entry does. It gets a map and the caption. The map has the
    `:uid` of the block and the `:text` of the block without what was typed for the
    menu.
  - `:after`: the caption of a built-in entry that the entries follow. Optional.
  - `:waiting?` and `:when-here!`: for entries that can be on their way. The first
    checks whether some are. The second calls the function that it gets when all are
    here. Optional.

  The built-in entries keep their order. The entries of a command with `:after`
  come right after that entry. All others come at the end, as do those whose
  `:after` entry is not in the menu now. In one place, commands go by `:id`, and
  each keeps the order of its own entries."
  slash-commands/add-command!)
