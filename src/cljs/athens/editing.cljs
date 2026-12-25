(ns athens.editing
  "Moves of the editor: a click on a block, and the edits of the outline that
  move it: Enter, Backspace, indent and unindent.

  A key can follow one of these before a frame passes. Each command here
  applies its edit, renders, and moves focus and caret before it returns.
  Call them from DOM event handlers only, never from a re-frame handler."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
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


;; Dispatches `event`, which puts the caret in what was just opened. Not on a
;; coarse pointer, where a script cannot open the keyboard: what opens is there
;; to be read, and a tap edits it. Whatever opens a page goes through this.
(rf/reg-event-fx
  :editing/opened
  (fn [{:keys [db]} [_ event]]
    (when-not (screen/coarse-pointer? db)
      {:dispatch event})))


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


(defn- save-draft!
  "Saves what the editor holds before an edit moves or splits its block. The
  editor takes the edited string only when its own draft is in the graph, and a
  draft left behind would later overwrite the edit. Returns true when the draft
  had unsaved text."
  [uid string]
  (let [[uid] (db/uid-and-embed-id uid)]
    (when (and string
               (db/e-by-av :block/uid uid)
               (not= string (common-db/get-block-string @db/dsdb uid)))
      (transact! (graph-ops/build-block-save-op @db/dsdb uid string))
      (r/flush)
      true)))


(defn- apply-edit!
  "Applies the edit that `build` returns: a map of `:op`, the `:uid` whose
  editor takes the next key, the caret `:index` there and the `:mentions` to
  check, or nil. An unsaved draft is saved first, unless the edit
  `:carries-draft?`: then both are one event, and one undo."
  [[draft-uid draft] build]
  (let [edit                                (build)
        saved?                              (when-not (:carries-draft? edit)
                                              (save-draft! draft-uid draft))
        {:keys [op uid index mentions]
         :or   {mentions (when saved? [[(first (db/uid-and-embed-id draft-uid)) draft]])}
         :as   edit}                        (if saved? (build) edit)]
    (when (and edit (transact! op))
      (edit! uid index))
    (doseq [[block-uid string] mentions]
      (rf/dispatch [:check-for-mentions block-uid string]))))


(defn in-embed
  "The uid that the block `uid` goes by inside the embed `embed-id`. Outside an
  embed, `embed-id` is nil, and it goes by `uid`."
  [uid embed-id]
  (str uid (when embed-id
             (str "-embed-" embed-id))))


;; Positions

(defn indent-target
  "Where indenting the block `uid` would move it, as `{:block/uid :relation}`, or
  nil when it cannot be indented."
  [uid]
  (let [db       @db/dsdb
        siblings (db/sibling-uids uid)
        prev-uid (:block/uid (db/nth-sibling uid :before))]
    (when (and prev-uid (not= uid (first siblings)))
      {:block/uid prev-uid
       :relation  (if-let [prop-key (common-db/property-key db [:block/uid uid])]
                    {:page/title prop-key}
                    (if (seq (common-db/sorted-prop+children-uids db [:block/uid prev-uid]))
                      :last
                      :first))})))


(defn embed-root?
  "Is `uid`, as it goes by in an embed, the block that the embed around `element`
  shows?"
  [element uid]
  (= uid (some-> element
                 (.closest ".block-embed")
                 .-firstChild
                 (.getAttribute "data-uid"))))


(defn unindent-blocked?
  "Is a block under `parent` already as far out as this view lets it go?"
  [parent context-root-uid]
  (boolean (or (:node/title parent)
               (= context-root-uid (:block/uid parent)))))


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
  (let [new-uid (common.utils/gen-block-uid)]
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


(defn- changed-text
  "The mentions to check once `string` is saved in the block `uid`: none when the
  block holds it already."
  [uid string]
  (when (not= string (common-db/get-block-string @db/dsdb uid))
    [[uid string]]))


(defn- indent-edit
  [{:keys [uid embed-id string index]}]
  (when-let [{prev-uid :block/uid :keys [relation]} (indent-target uid)]
    (let [db     @db/dsdb
          prev   (common-db/get-block db [:block/uid prev-uid])
          closed (and (not (:block/open prev))
                      (seq (common-db/sorted-prop+children-uids db [:block/uid prev-uid])))]
      {:carries-draft? true
       :mentions (changed-text uid string)
       :op  (composite-ops/make-consequence-op {:op/type :indent}
                                               (cond-> [(graph-ops/build-block-save-move-op db uid prev-uid relation string)]
                                                 closed (conj (atomic-graph-ops/make-block-open-op prev-uid true))))
       :uid (in-embed uid embed-id)
       :index index})))


(defn- unindent-edit
  [{:keys [uid textarea context-root-uid embed-id string index]}]
  (let [db               @db/dsdb
        property-key     (common-db/property-key db [:block/uid uid])
        parent           (common-db/get-parent db (common-db/e-by-av db :block/uid uid))
        parent-of-parent (->> parent
                              :db/id
                              (common-db/get-parent db)
                              :block/uid)]
    (when-not (or (embed-root? textarea (in-embed (:block/uid parent) embed-id))
                  (unindent-blocked? parent context-root-uid))
      {:carries-draft? true
       :mentions (changed-text uid string)
       :op  (cond
              property-key        (graph-ops/build-block-save-move-op db uid parent-of-parent {:page/title property-key} string)
              (:block/key parent) (graph-ops/build-block-save-move-op db uid parent-of-parent :first string)
              :else               (graph-ops/build-block-save-move-op db uid (:block/uid parent) :after string))
       :uid (in-embed uid embed-id)
       :index index})))


(defn- enter-edit
  "- If block is a property, split it into itself and a first child
  - If block is open, has children, and caret at end, create new child
  - If block is CLOSED, has children, and caret at end, add a sibling block.
  - If value is empty and a root block, add a sibling block.
  - If caret is not at start, split block in half.
  - If block has children and is closed, if at end, just add another child.
  - If block has children and is closed and is in middle of block, split block.
  - If value is empty, unindent.
  - If caret is at start and there is a value, create new block below but keep same block index."
  [uid {:keys [value start target]}]
  (let [root-embed?                         (embed-root? target uid)
        [uid embed-id]                      (db/uid-and-embed-id uid)
        block                               (db/get-block [:block/uid uid])
        block-properties                    (common-db/get-block-property-document @db/dsdb [:block/uid uid])
        has-comments?                       (not-empty (get block-properties ":comment/threads"))
        block-has-comments-but-no-children? (and has-comments?
                                                 (empty? (:block/children block)))
        {parent-uid :block/uid
         :as        parent}                 (db/get-parent [:block/uid uid])
        is-parent-root-embed?               (embed-root? target (in-embed parent-uid embed-id))
        root-block?                         (boolean (:node/title parent))
        context-root-uid                    (get-in @rf-db/app-db [:current-route :path-params :id])
        ;; A typed block's slot properties live in its rail, not the
        ;; outline - counting them made Enter at the end of its title add a
        ;; child instead of a sibling.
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
        unindent                            #(unindent-edit {:uid              uid
                                                             :textarea         target
                                                             :context-root-uid context-root-uid
                                                             :embed-id         embed-id
                                                             :string           ""})]
    (assert parent-uid (str "[Enter] no parent for block-uid: " uid))
    (cond
      (and block-has-comments-but-no-children?
           caret-at-the-end-of-text)          (sibling)
      (:block/key block)                      (split :first)
      (and (:block/open block)
           has-children?
           caret-at-the-end-of-text)          (new-block-edit uid :first)
      (and embed-id root-embed?
           caret-at-the-end-of-text)          (open-block-add-child-edit uid)
      (and (not (:block/open block))
           has-children?
           caret-at-the-end-of-text)          (sibling)
      (and (empty? value)
           (or (= context-root-uid parent-uid)
               root-block?))                  (sibling)
      (and (:block/open block)
           embed-id root-embed?
           (not caret-at-the-end-of-text))    (split :first)
      (and (empty? value) embed-id
           (not is-parent-root-embed?))       (unindent)
      (and (empty? value) embed-id
           is-parent-root-embed?)             (sibling)
      (not caret-at-the-start-of-text)        (split :after)
      (empty? value)                          (unindent)
      caret-at-the-start-of-text              (new-block-edit uid :before))))


(defn- backspace-edit
  "Removes the block at `uid` and appends `value`, its string, to the block
  before it. A property is moved out to its parent instead. Returns nil when the
  block has to stay."
  [uid value]
  (let [root-embed?            (embed-root? (js/document.getElementById (str "editable-uid-" uid)) uid)
        db                     @db/dsdb
        [uid embed-id]         (common-db/uid-and-embed-id uid)
        block                  (common-db/get-block db [:block/uid uid])
        children-uids          (common-db/sorted-prop+children-uids db [:block/uid uid])
        parent                 (common-db/get-parent db [:block/uid uid])
        prev-block-uid         (db/prev-block-uid uid)
        prev-block             (common-db/get-block db [:block/uid prev-block-uid])
        prev-sib               (db/nth-sibling uid :before)
        prev-sib-children-uids (common-db/sorted-prop+children-uids db [:block/uid (:block/uid prev-sib)])]
    (cond
      (or (not parent)
          root-embed?
          (and (seq children-uids) (seq prev-sib-children-uids))
          (and (seq children-uids) (= parent prev-block)))
      nil

      (:block/key block)
      {:op  (graph-ops/build-block-save-move-op db uid (:block/uid parent) :first value)
       :uid uid}

      :else
      {:op    (graph-ops/build-block-remove-merge-op db uid prev-block-uid value)
       :uid   (in-embed prev-block-uid embed-id)
       :index (count (:block/string prev-block))})))


;; Commands

(defn enter!
  "Does what Enter does in the block at `uid`. `key-down` holds the editor's
  `:target`, its `:value` and the caret `:start`."
  [uid {:keys [value] :as key-down}]
  (apply-edit! [uid value] #(enter-edit uid key-down)))


(defn split-block!
  "Splits `value` at `index` into the block at `uid` and a new one at
  `relation` to it."
  [{:keys [uid value] :as split}]
  (apply-edit! [uid value] #(split-block-edit split)))


(defn add-child!
  "Gives the block or page at `uid` an empty first child."
  [uid]
  (apply-edit! nil #(new-block-edit uid :first)))


(defn backspace!
  "Does what Backspace does at the start of the block at `uid`, which holds
  `value`. `draft`, a `[uid string]` pair, is the focused editor when that is
  another block."
  ([uid value]
   (backspace! uid value [uid value]))
  ([uid value draft]
   (apply-edit! draft #(backspace-edit uid value))))


(defn unindent!
  "Moves the block at `:uid` out one level, saving `:string` in it.
  The caret goes to `:index`."
  [{:keys [uid string] :as args}]
  (apply-edit! [uid string] #(unindent-edit args)))


(defn indent!
  "Moves the block at `:uid` in one level, saving `:string` in it.
  The caret goes to `:index`."
  [{:keys [uid string] :as args}]
  (apply-edit! [uid string] #(indent-edit args)))
