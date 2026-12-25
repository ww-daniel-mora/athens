(ns athens.editing
  "Moves of the editor: a click on a block, and the edits of the outline that
  move it, Enter, Backspace and unindent.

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
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]))


(rf/reg-event-db
  :editing/render
  ;; The editor of `uid` mounts on the next render. :editing/uid then moves
  ;; focus to it.
  (fn [db [_ uid]]
    (assoc db :editing/uid uid)))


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


(defn- in-embed
  [uid embed-id]
  (str uid (when embed-id
             (str "-embed-" embed-id))))


;; Positions

(defn get-prev-block-uid-and-target-rel
  [uid]
  (let [db                        @db/dsdb
        prev-block-uid            (:block/uid (db/nth-sibling uid :before))
        prev-block-children?      (if prev-block-uid
                                    (seq (common-db/sorted-prop+children-uids db [:block/uid prev-block-uid]))
                                    nil)
        prop-key                  (common-db/property-key db [:block/uid uid])
        target-rel                (cond
                                    prop-key             {:page/title prop-key}
                                    prev-block-children? :last
                                    :else                :first)]
    [prev-block-uid target-rel]))


(defn block-save-block-move-composite-op
  [source-uid ref-uid relation string]
  (let [db            @db/dsdb
        block-save-op (graph-ops/build-block-save-op db source-uid string)
        position      (common-db/compat-position db {:block/uid ref-uid
                                                     :relation relation})
        block-move-op (graph-ops/build-block-move-op db source-uid position)]
    (composite-ops/make-consequence-op {:op/type :block-save-block-move}
                                       [block-save-op
                                        block-move-op])))


(defn indent-target
  "The uid of the block that indenting `uid` would move it under, or nil when it
  cannot be indented."
  [uid]
  (when-not (= uid (first (db/sibling-uids uid)))
    (first (get-prev-block-uid-and-target-rel uid))))


(defn embed-root?
  "Is `parent-uid` the block that the embed around `textarea` shows?"
  [textarea parent-uid embed-id]
  (= (some-> textarea
             (.. (closest ".block-embed"))
             (. -firstChild)
             (.getAttribute "data-uid"))
     (str parent-uid "-embed-" embed-id)))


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
  "Opens `block-uid` and gives it an empty first child under `ref-uid`."
  [block-uid ref-uid]
  (let [{:keys [op uid]} (new-block-edit ref-uid :first)]
    {:op  (composite-ops/make-consequence-op {:op/type :open-block-add-child}
                                             [(atomic-graph-ops/make-block-open-op block-uid true)
                                              op])
     :uid uid}))


(defn- split-block-edit
  "Moves what follows `index` in `value` to a new block."
  [{:keys [uid value index navigation-uid relation]}]
  (let [new-uid (common.utils/gen-block-uid)]
    ;; At the end of the text the block keeps all of `value`, so its editor
    ;; and the graph agree without a save of their own.
    {:carries-draft? (= index (count value))
     :op             (graph-ops/build-block-split-op @db/dsdb
                                                     {:old-block-uid  uid
                                                      :new-block-uid  new-uid
                                                      :string         value
                                                      :index          index
                                                      :navigation-uid navigation-uid
                                                      :relation       relation})
     :uid            new-uid
     ;; Each half is checked against the block that holds it.
     :mentions       [[uid (subs value 0 index)]
                      [new-uid (subs value index)]]}))


(defn- unindent-edit
  [{:keys [uid textarea context-root-uid embed-id string editing-uid]}]
  (let [db               @db/dsdb
        property-key     (common-db/property-key db [:block/uid uid])
        parent           (common-db/get-parent db (common-db/e-by-av db :block/uid uid))
        parent-of-parent (->> parent
                              :db/id
                              (common-db/get-parent db)
                              :block/uid)]
    (when-not (or (embed-root? textarea (:block/uid parent) embed-id)
                  (unindent-blocked? parent context-root-uid))
      {:op  (cond
              property-key        (block-save-block-move-composite-op uid parent-of-parent {:page/title property-key} string)
              (:block/key parent) (block-save-block-move-composite-op uid parent-of-parent :first string)
              :else               (block-save-block-move-composite-op uid (:block/uid parent) :after string))
       :uid (in-embed (or editing-uid uid) embed-id)})))


(defn- enter-edit
  "- If block is a property, always open and create a new child
  - If block is open, has children, and caret at end, create new child
  - If block is CLOSED, has children, and caret at end, add a sibling block.
  - If value is empty and a root block, add a sibling block.
  - If caret is not at start, split block in half.
  - If block has children and is closed, if at end, just add another child.
  - If block has children and is closed and is in middle of block, split block.
  - If value is empty, unindent.
  - If caret is at start and there is a value, create new block below but keep same block index."
  [uid {:keys [value start target]} navigation-uid]
  (let [root-embed?                         (= (some-> target
                                                       (.. (closest ".block-embed"))
                                                       (. -firstChild)
                                                       (.getAttribute "data-uid"))
                                               uid)
        [uid embed-id]                      (db/uid-and-embed-id uid)
        block                               (db/get-block [:block/uid uid])
        block-properties                    (common-db/get-block-property-document @db/dsdb [:block/uid uid])
        has-comments?                       (not-empty (get block-properties ":comment/threads"))
        block-has-comments-but-no-children? (and has-comments?
                                                 (empty? (:block/children block)))
        {parent-uid :block/uid
         :as        parent}                 (db/get-parent [:block/uid uid])
        is-parent-root-embed?               (embed-root? target parent-uid embed-id)
        root-block?                         (boolean (:node/title parent))
        context-root-uid                    (get-in @rf-db/app-db [:current-route :path-params :id])
        ref-uid                             (or navigation-uid (:block/uid block))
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
                                                                 :navigation-uid navigation-uid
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
           caret-at-the-end-of-text)          (new-block-edit ref-uid :first)
      (and embed-id root-embed?
           caret-at-the-end-of-text)          (open-block-add-child-edit (:block/uid block) ref-uid)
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
      caret-at-the-start-of-text              (new-block-edit (or navigation-uid uid) :before))))


(defn- backspace-edit
  "Removes the block at `uid` and appends `value`, its string, to the block
  before it. A property is moved out to its parent instead. Returns nil when the
  block has to stay."
  [uid value]
  (let [root-embed?            (= (some-> (str "#editable-uid-" uid)
                                          js/document.querySelector
                                          (.. (closest ".block-embed"))
                                          (. -firstChild)
                                          (.getAttribute "data-uid"))
                                  uid)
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
      {:op  (block-save-block-move-composite-op uid (:block/uid parent) :first value)
       :uid uid}

      :else
      {:op    (graph-ops/build-block-remove-merge-op db uid prev-block-uid value)
       :uid   (in-embed prev-block-uid embed-id)
       :index (count (:block/string prev-block))})))


;; Commands

(defn enter!
  "Does what Enter does in the block at `uid`. `key-down` holds the editor's
  `:target`, its `:value` and the caret `:start`."
  [uid {:keys [value] :as key-down} navigation-uid]
  (apply-edit! [uid value] #(enter-edit uid key-down navigation-uid)))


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
  "Moves the block at `:uid` out one level, saving `:string` in it."
  [{:keys [uid editing-uid string] :as args}]
  (apply-edit! [(or editing-uid uid) string] #(unindent-edit args)))
