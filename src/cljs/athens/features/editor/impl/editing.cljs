(ns ^:no-doc athens.features.editor.impl.editing
  "Moves of the editor: a click on a block, the edits of the outline that move
  it (Enter, Backspace, indent and unindent), and whether a page opens for
  reading or for typing. The events that only put the caret in a block, such as
  `:editing/uid`, are in `athens.features.editor.impl.events`.

  A key can follow one of these before a frame passes. Each command here
  applies its edit, renders, and moves focus and caret before it returns. Only
  `undo!` leaves its edit to the event queue.

  The `uid` that a command takes is the one that the editor goes by, so inside an
  embed the uid of `athens.lib.embeds.core/inside`.
  Call them from DOM event handlers only, never from a re-frame handler. A key's
  handler also cancels the key: the browser would apply it to the new editor."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.events.when-here              :as when-here]
    [athens.features.graph.core           :as graph]
    [athens.lib.editor-elements.core      :as editor-elements]
    [athens.lib.embeds.core               :as embeds]
    [athens.lib.text-field.core           :as text-field]
    [athens.lib.undo.core                 :as undo]
    [athens.router                        :as router]
    [athens.screen                        :as screen]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]))


(rf/reg-event-db
  :editing/render
  ;; The editor of `uid` mounts on the next render. :editing/uid then moves
  ;; focus to it.
  (fn [db [_ uid]]
    (assoc db :editing/uid uid)))


(defn- opens-to-be-read?
  "Is what opens there to be read, until a tap edits it? With a finger, yes: a
  script cannot open the keyboard."
  []
  (screen/coarse-pointer?))


;; Puts the caret in the block `uid` of what has opened, if that is not to be read.
;; The router says that a page has opened (:editing/page-opened). This is for what
;; appears after that, or beside it: a block found by search, or today's note, which
;; is made once the daily notes are open.
(rf/reg-event-fx
  :editing/block-opened
  (fn [_ [_ uid]]
    (when-not (opens-to-be-read?)
      {:dispatch [:editing/uid uid]})))


;; Someone has just made a page, whose first block is `uid`: it opens for typing.
(rf/reg-event-fx
  :editing/page-made
  (fn [{:keys [db]} [_ uid]]
    {:db       (assoc db ::new-block uid)
     :dispatch [:editing/uid uid]}))


;; Where the caret is because a page opened, until someone uses it there.
(defonce ^:private put-in (atom nil))


(defn put-by-athens?
  "Is the caret in the block `uid` only because its page opened? Not any more once
  someone clicks in a block or presses a key in it."
  [uid]
  (= uid @put-in))


(defn- uses-caret?
  [e]
  (if (= "keydown" (.-type e))
    (not (or (and (or (.-altKey e) (.-ctrlKey e)) (not (text-field/writes-with-alt-gr? e)))
             (.-metaKey e)
             (#{"Alt" "Control" "Meta" "Shift"} (.-key e))))
    (some? (.closest (.-target e) ".block-content"))))


(rf/reg-fx
  ::note-put!
  (fn [uid]
    (reset! put-in uid)
    (let [used! (atom nil)
          types ["keydown" "pointerdown"]]
      (reset! used! (fn [e]
                      (when (uses-caret? e)
                        (when (= uid @put-in)
                          (reset! put-in nil))
                        (doseq [type types]
                          (.removeEventListener js/document type @used! true)))))
      (doseq [type types]
        (.addEventListener js/document type @used! true)))))


;; A page has opened: the router says so for each one. `page-uid` is nil for one that
;; shows no blocks, such as the graph. The caret goes to its first block, or editing
;; ends if the page is to be read. One just made is to be typed in.
(rf/reg-event-fx
  :editing/page-opened
  (fn [{:keys [db]} [_ page-uid]]
    (let [{:keys [::new-block] uid :editing/uid} db
          ;; With some of its blocks here, the first of those need not be the first.
          first-uid (when (and page-uid (not (graph/loading? :block page-uid)))
                      (db/get-first-child-uid page-uid @db/dsdb))
          made?     (and new-block (= new-block uid first-uid))]
      (if (and (opens-to-be-read?) (not made?))
        {:db (assoc db ::new-block nil :editing/uid nil)}
        (cond-> {:db (assoc db ::new-block nil)}
          first-uid                        (assoc :dispatch [:editing/uid first-uid] ::note-put! first-uid)
          (and page-uid (not first-uid)) (assoc ::when-loaded! page-uid))))))


;; For a page whose blocks were not here when it opened. Someone who does something in the
;; meantime does not get the caret any more.
(rf/reg-fx
  ::when-loaded!
  (fn [page-uid]
    (when (graph/loading? :block page-uid)
      (let [look (atom nil)
            end! (atom nil)]
        (reset! end! (fn []
                       (r/dispose! @look)
                       (doseq [type ["keydown" "pointerdown"]]
                         (.removeEventListener js/document type @end! true))))
        (doseq [type ["keydown" "pointerdown"]]
          (.addEventListener js/document type @end! true))
        (reset! look (r/track! (fn []
                                 (when-not (graph/loading? :block page-uid)
                                   (@end!)
                                   (rf/dispatch [::page-loaded page-uid])))))))))


(rf/reg-event-fx
  ::page-loaded
  (fn [{:keys [db]} [_ page-uid]]
    (when (and (nil? (:editing/uid db))
               (or (= page-uid (router/current-route-uid-compat-value db))
                   (= :home (router/current-route-name-value db))))
      {:dispatch [:editing/page-opened page-uid]})))


(defn edit!
  "Moves the editor to the block or page at `uid`. The caret goes to `index`
  when given."
  ([uid]
   (edit! uid nil))
  ([uid index]
   (rf/dispatch-sync [:editing/render uid])
   (r/flush)
   (rf/dispatch-sync [:editing/uid uid index])))


(defn- transact!
  "Applies `op` to the graph at once. Returns false when the graph refuses it."
  [op]
  (let [before @db/dsdb]
    (rf/dispatch-sync [:resolve-transact-forward (common-events/build-atomic-event op)])
    (not (identical? before @db/dsdb))))


(defn- unsaved?
  "Is `string`, the draft in the editor of `uid`, not in the graph yet? An editor
  that does not show the last change of its block yet looks as if it had unsaved
  text: see `:editing/draw`."
  [uid string]
  (let [uid   (embeds/own-uid uid)
        ;; A page has none, and neither has a composer.
        saved (common-db/get-block-string @db/dsdb uid)]
    (boolean (and string saved (not= string saved)))))


;; Draws the changes of the graph at once. An undo or a redo ends with this: the next
;; key can come before the browser draws, and would save the text that was undone.
(rf/reg-event-fx
  :editing/draw
  (fn [_ _]
    (r/flush)
    {}))


(defn- save-draft!
  "Saves what the editor holds before an edit moves or splits its block. The
  editor takes the edited string only when its own draft is in the graph, and a
  draft left behind would later overwrite the edit. Returns whether the draft was
  `:saved` or `:refused`, or nil when it had no unsaved text."
  [uid string]
  (let [uid   (embeds/own-uid uid)]
    (when (unsaved? uid string)
      (if (transact! (graph-ops/build-block-save-op @db/dsdb uid string))
        (do (r/flush) :saved)
        :refused))))


(defn- apply-edit!
  "Applies the edit that `build` returns: a map of `:op`, the `:uid` whose
  editor takes the next key, the caret `:index` there and the `:mentions` to
  check, or nil. An unsaved draft is saved first, unless the edit
  `:carries-draft?`: then both are one event, and one undo. When the save is
  refused the editor stays where it is, with its text. The mentions in a saved
  draft count for the block that holds its text afterwards."
  [[draft-uid draft] build]
  (let [edit                                (build)
        draft-is                            (when-not (:carries-draft? edit)
                                              (save-draft! draft-uid draft))
        {:keys [op uid index mentions]
         :as   edit}                        (case draft-is
                                              :saved   (build)
                                              :refused nil
                                              edit)
        done?                               (and edit (transact! op))]
    (when done?
      (edit! uid index))
    (doseq [[block-uid string] (or (when done? mentions)
                                   (when (= :saved draft-is)
                                     [[(->> [draft-uid uid]
                                            (map embeds/own-uid)
                                            (filter #(common-db/known? @db/dsdb %))
                                            first)
                                       draft]]))]
      (rf/dispatch [:check-for-mentions block-uid string]))))


;; Positions

(defn indent-target
  "Where indenting the block `uid` would move it, as `{:block/uid :relation}`, or
  nil when it cannot be indented."
  [uid]
  (let [db       @db/dsdb
        uid      (embeds/own-uid uid)
        siblings (db/sibling-uids uid)
        prev-uid (:block/uid (db/nth-sibling uid :before))]
    (when (and prev-uid (not= uid (first siblings)))
      {:block/uid prev-uid
       :relation  (if-let [prop-key (common-db/property-key db [:block/uid uid])]
                    {:page/title prop-key}
                    (if (seq (common-db/sorted-prop+children-uids db [:block/uid prev-uid]))
                      :last
                      :first))})))


(defn- embed-root
  "The uid of the block that the embed or reference around `element` shows, or
  nil outside one. What is next to that block is not on screen there, so an edit
  may not leave it."
  [element]
  (some-> element
          (.closest ".block-embed")
          .-firstChild
          (.getAttribute "data-uid")))


(defn- embed-root?
  "Is the block `uid` the one that the embed around `element` shows?"
  [element uid]
  (and (some? uid)
       (= uid (embed-root element))))


(defn- in-same-embed?
  "Is the block `uid` under the one that the embed around `element` shows? Every
  block is when there is no embed."
  [element uid]
  (let [root (embed-root element)]
    (or (nil? root)
        (boolean (some (comp #{root} :block/uid)
                       (db/get-parents-recursively [:block/uid uid]))))))


(defn can-leave?
  "Can a block move out of `parent`, which is a map with `:block/uid` and, for a page,
  `:node/title`? Not out of a page, the zoomed block, or the block that the embed
  around `element` shows."
  [parent element context-root-uid]
  (not (or (nil? parent)
           (:node/title parent)
           (= context-root-uid (:block/uid parent))
           (embed-root? element (:block/uid parent)))))


(defn unindent-parent
  "The parent that the block `uid` would move out of, or nil when it cannot be
  unindented: it is on the first level of the page, of the zoomed block, or of the
  embed around `element`."
  [{:keys [uid element context-root-uid]}]
  (let [parent (common-db/get-parent @db/dsdb [:block/uid (embeds/own-uid uid)])]
    (when (can-leave? parent element context-root-uid)
      parent)))


;; What the edits read
;;
;; The browser can have a part of the graph. A block can be on the screen without those
;; beside it, such as in the list of links to a page. What moves or removes it reads those.

;; For the next key, when someone starts to edit the block `uid`.
(rf/reg-fx
  ::load-beside
  (fn [uid]
    (graph/when-here! [[:siblings (embeds/own-uid uid)]] (constantly nil) (constantly nil))))


(defn- once-here!
  "Calls `edit!` once these reads are here, which is at once most of the time. If not, then
  only when the editor still has the same block and text: `draft`, or nil for no editor."
  [reads draft edit!]
  (let [at-once? (volatile! true)]
    (when-here/do! reads #(when (or @at-once? (= draft (editor-elements/focused)))
                            (edit!)))
    (vreset! at-once? false)))


;; Edits

;; The editor of a new block is known by its plain uid, inside an embed too:
;; only the block an embed points at carries the embed's id.

(defn- new-block-edit
  "An empty block at `relation` to `ref-uid`."
  [ref-uid relation]
  (let [new-uid  (common.utils/gen-block-uid)
        position (common-db/compat-position @db/dsdb {:block/uid ref-uid
                                                      :relation  relation})]
    {:op  (atomic-graph-ops/make-block-new-op new-uid position)
     :uid new-uid}))


(defn- open-block-add-child-edit
  "Opens the block `block-uid` and gives it an empty first child."
  [block-uid]
  (let [{:keys [op uid]} (new-block-edit block-uid :first)]
    {:op  (composite-ops/make-consequence-op {:op/type :open-block-add-child}
                                             [(atomic-graph-ops/make-block-open-op block-uid true)
                                              op])
     :uid uid}))


(defn- split-block-edit
  "Moves what follows `index` in `value` to a new block."
  [{:keys [uid value index relation]}]
  (let [uid     (embeds/own-uid uid)
        new-uid (common.utils/gen-block-uid)]
    ;; At the end of the text the block keeps all of `value`, so its editor
    ;; and the graph agree without a save of their own.
    {:carries-draft? (= index (count value))
     :op             (graph-ops/build-block-split-op @db/dsdb
                                                     {:old-block-uid  uid
                                                      :new-block-uid  new-uid
                                                      :string         value
                                                      :index          index
                                                      :relation       relation})
     :uid            new-uid
     ;; Each half is checked against the block that holds it.
     :mentions       [[uid (subs value 0 index)]
                      [new-uid (subs value index)]]}))


(defn- mentions-to-check
  "The mentions to check once `string` is saved in the block `uid`: none when the
  block holds it already."
  [uid string]
  (when (not= string (common-db/get-block-string @db/dsdb uid))
    [[uid string]]))


(defn- indent-edit
  [{editor-uid :uid :keys [string]}]
  (when-let [{prev-uid :block/uid
              :keys    [relation]} (indent-target editor-uid)]
    (let [db     @db/dsdb
          uid    (embeds/own-uid editor-uid)
          prev   (common-db/get-block db [:block/uid prev-uid])
          closed (and (not (:block/open prev))
                      (seq (common-db/sorted-prop+children-uids db [:block/uid prev-uid])))]
      {:carries-draft? true
       :mentions       (mentions-to-check uid string)
       :op             (composite-ops/make-consequence-op
                         {:op/type :indent}
                         (cond-> [(graph-ops/build-block-save-move-op db uid prev-uid relation string)]
                           closed (conj (atomic-graph-ops/make-block-open-op prev-uid true))))
       :uid            editor-uid})))


(defn- unindent-edit
  [{editor-uid :uid :keys [string] :as block}]
  (when-let [{parent-uid :block/uid
              parent-key :block/key} (unindent-parent block)]
    (let [db           @db/dsdb
          uid          (embeds/own-uid editor-uid)
          property-key (common-db/property-key db [:block/uid uid])
          grandparent  (:block/uid (common-db/get-parent db [:block/uid parent-uid]))
          move         #(graph-ops/build-block-save-move-op db uid %1 %2 string)]
      {:carries-draft? true
       :mentions       (mentions-to-check uid string)
       :op             (cond
                         property-key (move grandparent {:page/title property-key})
                         parent-key   (move grandparent :first)
                         :else        (move parent-uid :after))
       :uid            editor-uid})))


(defn- enter-edit
  "A new block goes in the place that the caret and the block call for: beside it,
  under it, above it, or holding the text after the caret. An empty block that is
  not on the first level moves out instead."
  [editor-uid {:keys [value start target]}]
  (let [uid                                 (embeds/own-uid editor-uid)
        root-embed?                         (embed-root? target uid)
        block                               (db/get-block [:block/uid uid])
        block-properties                    (common-db/get-block-property-document @db/dsdb [:block/uid uid])
        has-comments?                       (not-empty (get block-properties ":comment/threads"))
        block-has-comments-but-no-children? (and has-comments?
                                                 (empty? (:block/children block)))
        {parent-uid :block/uid
         :as        parent}                 (db/get-parent [:block/uid uid])
        is-parent-root-embed?               (embed-root? target parent-uid)
        root-block?                         (boolean (:node/title parent))
        context-root-uid                    (get-in @rf-db/app-db [:current-route :path-params :id])
        ;; A typed block's slot properties live in its rail, not the
        ;; outline. Counted, they would make Enter at the end of its title add
        ;; a child instead of a sibling.
        has-children?                       (seq (common-db/outline-prop+children-uids @db/dsdb [:block/uid uid]))
        caret-at-the-end-of-text            (= start
                                               (count value))
        caret-at-the-start-of-text          (and (zero? start)
                                                 value)
        sibling                             #(new-block-edit (:block/uid block) :after)
        split                               (fn [relation]
                                              (split-block-edit {:uid            uid
                                                                 :value          value
                                                                 :index          start
                                                                 :relation       relation}))
        unindent                            #(unindent-edit {:uid              editor-uid
                                                             :element          target
                                                             :context-root-uid context-root-uid
                                                             :string           ""})]
    (assert parent-uid (str "[Enter] no parent for block-uid: " uid))
    (cond
      (and block-has-comments-but-no-children?
           caret-at-the-end-of-text)          (sibling)
      (:block/key block)                      (split :first)
      (and (:block/open block)
           has-children?
           caret-at-the-end-of-text)          (new-block-edit uid :first)
      (and root-embed?
           caret-at-the-end-of-text)          (open-block-add-child-edit uid)
      (and (not (:block/open block))
           has-children?
           caret-at-the-end-of-text)          (sibling)
      (and (empty? value)
           (or (= context-root-uid parent-uid)
               root-block?))                  (sibling)
      (and (:block/open block)
           root-embed?
           (not caret-at-the-end-of-text))    (split :first)
      (and (empty? value)
           is-parent-root-embed?)             (sibling)
      (not caret-at-the-start-of-text)        (split :after)
      (empty? value)                          (unindent)
      caret-at-the-start-of-text              (new-block-edit uid :before))))


(defn- backspace-edit
  "Removes the block at `uid` and appends `value`, its string, to the block
  before it. A property is moved out to its parent instead. Returns nil when the
  block has to stay. `element` is the editor that has the key."
  [uid value element]
  (let [db                     @db/dsdb
        embed-id               (embeds/embed-of uid)
        uid                    (embeds/own-uid uid)
        block                  (common-db/get-block db [:block/uid uid])
        children-uids          (common-db/sorted-prop+children-uids db [:block/uid uid])
        parent                 (common-db/get-parent db [:block/uid uid])
        prev-block-uid         (db/prev-block-uid uid)
        prev-block             (common-db/get-block db [:block/uid prev-block-uid])
        prev-sib               (db/nth-sibling uid :before)
        prev-sib-children-uids (common-db/sorted-prop+children-uids db [:block/uid (:block/uid prev-sib)])]
    (cond
      (or (not parent)
          (not (in-same-embed? element uid))
          (and (seq children-uids) (seq prev-sib-children-uids))
          (and (seq children-uids) (= parent prev-block)))
      nil

      (:block/key block)
      {:op  (graph-ops/build-block-save-move-op db uid (:block/uid parent) :first value)
       :uid uid}

      :else
      {:op    (graph-ops/build-block-remove-merge-op db uid prev-block-uid value)
       :uid   (embeds/inside prev-block-uid embed-id)
       :index (count (:block/string prev-block))})))


;; Commands

(defn enter!
  "Does what Enter does in the block at `uid`. `key-down` holds the editor's
  `:target`, its `:value` and the caret `:start`."
  [uid {:keys [value] :as key-down}]
  (let [own-uid (embeds/own-uid uid)]
    ;; What is in the block goes along when it is split. An empty one can move out.
    (once-here! (cond-> [[:block own-uid]]
                  (empty? value) (conj [:siblings own-uid]))
                [uid value]
                (fn [] (apply-edit! [uid value] #(enter-edit uid key-down))))))


(defn split-block!
  "Splits `value` at `index` into the block at `uid` and a new one at
  `relation` to it."
  [{:keys [uid value] :as split}]
  (once-here! [[:block (embeds/own-uid uid)]] [uid value]
              (fn [] (apply-edit! [uid value] #(split-block-edit split)))))


(defn add-child!
  "Gives the block or page at `uid` an empty first child."
  [uid]
  (apply-edit! nil #(new-block-edit (embeds/own-uid uid) :first)))


(defn backspace!
  "Does what Backspace does at the start of the block at `uid`, which holds
  `value`. `element` is the editor that has the key. `draft`, a `[uid string]`
  pair, is what that editor holds when it is another block's."
  ([uid value element]
   (backspace! uid value element [uid value]))
  ([uid value element draft]
   (let [own-uid (embeds/own-uid uid)
         beside  [:siblings own-uid]]
     (once-here! [beside] draft
                 (fn []
                   ;; What is in it goes along to the end of the block before.
                   (once-here! (if (common-db/property-key @db/dsdb [:block/uid own-uid])
                                 [beside]
                                 [[:around own-uid] [:tree (:block/uid (db/nth-sibling own-uid :before))]])
                               draft
                               (fn [] (apply-edit! draft #(backspace-edit uid value element)))))))))


(defn unindent!
  "Moves the block at `:uid` out one level, saving `:string` in it.
  What was selected stays selected. Does nothing when `unindent-parent` finds no
  parent; pass its keys, or the block can leave the zoomed block
  (`:context-root-uid`) or the embed around `:element` that it is in."
  [{:keys [uid string] :as args}]
  (once-here! [[:siblings (embeds/own-uid uid)]] [uid string]
              (fn [] (apply-edit! [uid string] #(unindent-edit args)))))


(defn indent!
  "Moves the block at `:uid` in one level, saving `:string` in it.
  What was selected stays selected. Does nothing without a block above to go under."
  [{:keys [uid string] :as args}]
  (once-here! [[:siblings (embeds/own-uid uid)]] [uid string]
              (fn [] (apply-edit! [uid string] #(indent-edit args)))))


(defn can-undo?
  "Would `undo!` undo something, in the app state `app-db` and with `string` in
  the editor of `uid`?"
  [app-db uid string]
  (or (pos? (undo/count-undo app-db))
      (unsaved? uid string)))


(defn save-typed!
  "Saves the text that is typed in a block and not saved yet. Returns whether that was
  `:saved` or `:refused`, or nil when there is none."
  []
  ;; A page that is hidden is not drawn. Its editor can have a text from before the last
  ;; change of someone else, which is no draft.
  (r/flush)
  (when-let [[uid string] (editor-elements/focused)]
    (let [draft-is (save-draft! uid string)]
      (when (= :saved draft-is)
        (rf/dispatch [:check-for-mentions (embeds/own-uid uid) string]))
      draft-is)))


(defn undo!
  "Undoes the last edit. Text that is typed and not saved yet is the last edit.
  The save has happened when this returns, the undo is in the event queue."
  []
  (when-let [[uid string] (editor-elements/focused)]
    (save-draft! uid string))
  (rf/dispatch [:undo]))


;; Deleting a block that has no text to empty, such as a query or a typed block.

(defn can-delete?
  "Checks whether nothing but properties is under the block `block-uid`. False when that
  is not known yet."
  [block-uid]
  (and (graph/all-here? [[:block block-uid]])
       (empty? (common-db/get-children-uids @db/dsdb [:block/uid block-uid]))))


(defn delete-block!
  "Removes `block-uid` if `can-delete?`. `op-type` names the cause in the op log.
  Returns true when it removed the block, else nil."
  [op-type block-uid]
  (when (can-delete? block-uid)
    (rf/dispatch-sync [:resolve-transact-forward
                       (->> [(graph-ops/build-block-remove-op @db/dsdb block-uid)]
                            (composite-ops/make-consequence-op {:op/type op-type})
                            common-events/build-atomic-event)])
    true))


(defn delete-block-via-backspace!
  "Like `delete-block!`, and then puts the cursor in the block above."
  [op-type block-uid]
  (let [prev-uid (db/prev-block-uid block-uid)]
    (when (and (delete-block! op-type block-uid) prev-uid)
      (edit! prev-uid))))
