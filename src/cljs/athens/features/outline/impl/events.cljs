(ns ^:no-doc athens.features.outline.impl.events
  "The events that move and select blocks in the outline."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-graph-ops]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.events                        :as events]
    [athens.events.when-here              :as when-here]
    [athens.features.editor.core          :as editor]
    [athens.lib.editor-elements.core      :as editor-elements]
    [athens.lib.embeds.core               :as embeds]
    [athens.lib.links.core                :as links]
    [athens.lib.logging.core              :as log]
    [athens.router                        :as router]
    [athens.subs                          :as subs]
    [goog.dom                             :refer [getElement]]
    [re-frame.core                        :as rf]))


(rf/reg-event-db
  :mouse-down/set
  (fn [db _]
    (assoc db :mouse-down true)))


(rf/reg-event-db
  :mouse-down/unset
  (fn [db _]
    (assoc db :mouse-down false)))


(defn- select-up
  "db is threaded in from :selected/up's own reg-event-db cofx below - its
  sole caller - rather than subscribed here directly. rf/subscribe is
  only safe to call from a Reagent render pass; a plain event-handler-adjacent
  fn like this one has no reaction for it to attach to, so calling it here
  used to warn (\"Subscribe was called outside of a reactive context\") and
  leak - see the fuller writeup on
  athens.features.editor.impl.keydown/textarea-key-down, fixed the same
  way first."
  [app-db selected-items]
  (let [first-item       (first selected-items)
        o-embed          (embeds/embed-of first-item)
        prev-block-uid   (db/prev-block-uid first-item)
        prev-block-o-uid (embeds/own-uid prev-block-uid)
        prev-block       (db/get-block [:block/uid prev-block-o-uid])
        parent           (db/get-parent [:block/uid (embeds/own-uid first-item)])
        editing-uid      (subs/editing-uid-value app-db)
        editing-idx      (first (keep-indexed (fn [idx x]
                                                (when (= x editing-uid)
                                                  idx))
                                              selected-items))
        n                (count selected-items)
        new-items        (cond
                           ;; if prev-block is root node TODO: (OR context root), don't do anything
                           (and (zero? editing-idx) (> n 1)) (pop selected-items)
                           (:node/title prev-block) selected-items
                           ;; if prev block is parent, replace editing/uid and first item w parent; remove children
                           (= (:block/uid parent) prev-block-o-uid) (let [parent-children (-> (common-db/sorted-prop+children-uids @db/dsdb [:block/uid prev-block-uid])
                                                                                              set)
                                                                          to-keep         (->> selected-items
                                                                                               (map embeds/own-uid)
                                                                                               (filter (fn [x] (not (contains? parent-children x)))))
                                                                          new-vec         (into [prev-block-uid] to-keep)]
                                                                      new-vec)

                           ;; shift up started from inside the embed should not go outside embed block
                           o-embed (let [selected-uid (embeds/inside prev-block-o-uid o-embed)
                                         html-el      (editor-elements/editor selected-uid)]
                                     (if html-el
                                       (into [selected-uid] selected-items)
                                       selected-items))

                           :else (into [prev-block-uid] selected-items))]
    new-items))


(rf/reg-event-db
  :selected/up
  (fn [db [_ selected-items]]
    (assoc-in db [:selection :items] (select-up db selected-items))))


;; using a set or a hash map, we would need a secondary editing/uid to maintain the head/tail position
;; this would let us know if the operation is additive or subtractive
(rf/reg-event-db
  :selected/down
  (fn [db [_ selected-items]]
    (let [last-item         (last selected-items)
          next-block-uid    (db/next-block-uid last-item true)
          ordered-selection (cond-> (into [] selected-items)
                              next-block-uid (into [next-block-uid]))]
      (log/debug ":selected/down, new-selection:" (pr-str ordered-selection))
      (assoc-in db [:selection :items] ordered-selection))))


(defn- window-uid?
  "Returns true if uid matches the toplevel window.
  Only works for the main window. app-db is threaded in from the caller's
  own reg-event-fx :db cofx - see select-up's docstring above for why."
  [app-db uid]
  (let [uid        (embeds/own-uid uid)
        window-uid (router/current-route-uid-compat-value app-db)]
    (and uid window-uid (= uid window-uid))))


(rf/reg-event-fx
  :up
  (fn [{:keys [db]} [_ uid target-pos]]
    (let [prev-block-uid  (db/prev-block-uid uid)
          prev-block-uid' (when-not (window-uid? db prev-block-uid)
                            prev-block-uid)]
      {:dispatch [:editing/uid (or prev-block-uid' uid) target-pos]})))


(rf/reg-event-fx
  :down
  (fn [_ [_ uid target-pos]]
    (let [next-block-uid (db/next-block-uid uid)]
      #_(log/debug ::down (pr-str {:uid uid :target-pos target-pos :next-block-uid next-block-uid}))
      {:dispatch [:editing/uid (or next-block-uid uid) target-pos]})))


(defn- wait-for-rft-any-event
  "Like `wait-for-rft`, for `::indent-multi` and `::unindent-multi`, whose first event
  makes its operation itself. Any operation that ends in the meantime ends the
  wait too."
  [success-dispatch-n]
  [{:when       :seen?
    :events     :fail-resolve-forward-transact
    :halt?      true}
   {:when       :seen?
    :events     :success-resolve-forward-transact
    :dispatch-n success-dispatch-n
    :halt?      true}])


(rf/reg-event-fx
  ::indent-multi
  [(when-here/needs (fn [_ [_ {:keys [uids]}]] [[:siblings (embeds/own-uid (first uids))]]))]
  (fn [_ [_ {:keys [uids]}]]
    (log/debug "::indent-multi" (pr-str uids))
    (let [sanitized-selected-uids  (mapv embeds/own-uid uids)
          f-uid                    (first sanitized-selected-uids)
          dsdb                     @db/dsdb
          {target-uid :block/uid
           relation   :relation}   (editor/indent-target f-uid)
          same-parent?             (common-db/same-parent? dsdb sanitized-selected-uids)]
      (log/debug "::indent-multi same-parent?" same-parent? ", target" target-uid)
      (when (and same-parent? target-uid)
        {:fx [[:async-flow {:id             :indent-multi-async-flow
                            :db-path        [:async-flow :indent-multi]
                            :first-dispatch [::drop-multi-sibling {:source-uids sanitized-selected-uids
                                                                   :target-uid  target-uid
                                                                   :drag-target relation}]
                            :rules          (wait-for-rft-any-event [])}]]}))))


(rf/reg-event-fx
  ::unindent-multi
  (fn [{:keys [db]} [_ {:keys [uids]}]]
    (log/debug "::unindent-multi" uids)
    (let [editor-uid              (first uids)
          uid                     (embeds/own-uid editor-uid)
          sanitized-selected-uids (mapv embeds/own-uid uids)
          {parent-uid :block/uid} (when (common-db/same-parent? @db/dsdb sanitized-selected-uids)
                                    (editor/unindent-parent
                                      {:uid              uid
                                       ;; Selected blocks have no focus to tell which one it
                                       ;; is, when it is open twice. The first in the document
                                       ;; is the page's, as is the context root.
                                       :element          (getElement (editor-elements/editor-id editor-uid))
                                       :context-root-uid (get-in db [:current-route :path-params :id])}))]
      (when parent-uid
        {:fx [[:async-flow {:id             :unindent-multi-async-flow
                            :db-path        [:async-flow :unindent-multi]
                            :first-dispatch [::drop-multi-sibling {:source-uids  sanitized-selected-uids
                                                                   :target-uid   parent-uid
                                                                   :drag-target  :after}]
                            :rules          (wait-for-rft-any-event [])}]]}))))


(rf/reg-event-fx
  :block/move
  (fn [_ [_ {:keys [source-uid target-uid target-rel local-string] :as args}]]
    (log/debug ":block/move args" (pr-str args))
    (let [local-string (or local-string
                           (:block/string (common-db/get-block-document @db/dsdb [:block/uid source-uid])))
          event     (-> (graph-ops/build-block-save-move-op @db/dsdb source-uid target-uid target-rel local-string)
                        common-events/build-atomic-event)]
      {:fx [(events/transact-async-flow :block-move event [[:editing/uid source-uid]])]})))


(rf/reg-event-fx
  ::block-link
  (fn [_ [_ {:keys [source-uid target-uid target-rel] :as args}]]
    (log/debug "::block-link args" (pr-str args))
    (let [block-uid    (common.utils/gen-block-uid)
          atomic-event (common-events/build-atomic-event
                         (composite-ops/make-consequence-op {:op/type :block/link}
                                                            [(atomic-graph-ops/make-block-new-op block-uid
                                                                                                 {:block/uid target-uid
                                                                                                  :relation target-rel})
                                                             (atomic-graph-ops/make-block-save-op block-uid
                                                                                                  (links/block-ref source-uid))]))]
      {:fx [[:dispatch [:resolve-transact-forward atomic-event]]]})))


(rf/reg-event-fx
  ::drop-multi-child
  (fn [_ [_ {:keys [source-uids target-uid] :as args}]]
    (log/debug "::drop-multi-child args" (pr-str args))
    (let [atomic-op (graph-ops/block-move-chain @db/dsdb target-uid source-uids :first)
          event     (common-events/build-atomic-event atomic-op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))


(rf/reg-event-fx
  ::drop-multi-sibling
  (fn [_ [_ {:keys [source-uids target-uid drag-target] :as args}]]
    ;; When the selected blocks have same parent and are DnD under the same parent this event is fired.
    ;; This also applies if on selects multiple Zero level blocks and change the order among other Zero level blocks.
    (log/debug "::drop-multi-sibling args" (pr-str args))
    (let [rel-position drag-target
          atomic-op    (graph-ops/block-move-chain @db/dsdb target-uid source-uids rel-position)
          event        (common-events/build-atomic-event atomic-op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))


(rf/reg-event-fx
  :block/open
  (fn [_ [_ {:keys [block-uid open?] :as args}]]
    (log/debug ":block/open args" args)
    (let [event (common-events/build-atomic-event
                  (atomic-graph-ops/make-block-open-op block-uid open?))]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))
