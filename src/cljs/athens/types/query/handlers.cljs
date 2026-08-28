(ns athens.types.query.handlers
  "Graph-write logic for Queries, kept free of any UI/editor dependency -
  deliberately separate from athens.types.query.shared (which requires
  athens.views.blocks.editor for title-editor) so that
  athens.views.blocks.textarea-keydown (itself required BY editor.cljs)
  can call convert-block-to-query! below without a circular require.
  Mirrors the same split athens.types.tasks.handlers already uses for the
  identical reason.

  Also home to clear-namespaced-property!/delete-block-via-backspace! -
  generic (not Query-specific) helpers for the shared madlibs
  backspace-to-clear/backspace-to-delete behavior
  (athens.madlibs.stepper's own :on-backspace-try-clear/
  :on-backspace-exhausted), used by Board's and Task's own handlers.cljs.
  They live here rather than a new namespace of their own for the same
  no-editor-dependency reason as everything else in this file."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.utils.in-flight               :as in-flight]
    [re-frame.core                        :as rf]))


(defn already-a-query?
  [db uid]
  (= "[[athens/query]]" (common-db/get-entity-type db [:block/uid uid])))


(defn- query-property-uid
  [db query-uid prop-name]
  (or (-> (common-db/get-block-document db [:block/uid query-uid])
          :block/properties (get prop-name) :block/uid)
      (common.utils/gen-block-uid)))


(defn- save-property-ops
  [db query-uid prop-name prop-uid value]
  (cond-> []
    (not (common-db/block-exists? db [:block/uid prop-uid]))
    (conj (graph-ops/build-block-new-op
            db prop-uid {:block/uid query-uid :relation {:page/title prop-name}}))
    true
    (conj (graph-ops/build-block-save-op db prop-uid value))))


(defn convert-block-to-query!
  "Turns any block into a real [[athens/query]] entity in place - the
  /query slash command's entry point (see textarea_keydown.cljs's
  auto-complete-slash). Mirrors athens.types.tasks.handlers/
  convert-block-to-task!'s shape (one atomic composite event, an
  athens.utils.in-flight reservation guarding a second call racing the
  first before its write lands), but simpler: only :entity/type needs
  writing here. Every other config property (layout, select, filters,
  sort, group-by) already has a sensible fallback via DEFAULT-PROPS
  (athens.types.query.view), merged in reactively by get-query-props
  whenever a block's own property is absent - a fresh query block with
  nothing else set already renders a complete, working table with zero
  further writes. No-ops if the block is already a query."
  [{:block/keys [uid]}]
  (let [snapshot @db/dsdb]
    (when (and (not (already-a-query? snapshot uid))
               (in-flight/reserve! [:query-convert uid]))
      (let [entity-type-prop-uid (query-property-uid snapshot uid ":entity/type")
            ops                  (save-property-ops snapshot uid ":entity/type" entity-type-prop-uid "[[athens/query]]")
            event                (->> ops
                                      (composite-ops/make-consequence-op {:op/type :query/convert})
                                      common-events/build-atomic-event)]
        ;; Conversion is an input-mode transition, applied synchronously -
        ;; same reasoning as convert-block-to-task!'s own docstring: the
        ;; next keystroke must not land in the obsolete plain-block editor.
        (rf/dispatch-sync [:resolve-transact-forward event])
        (in-flight/release! [:query-convert uid])))))


(defn clear-namespaced-property!
  "The inverse of athens.types.query.shared/update-namespaced-property:
  removes the property child entirely (graph-ops/build-block-remove-op)
  instead of writing through it. update-namespaced-property's own
  build-block-save-op path is NOT a safe way to \"clear\" a property -
  passing nil as the new value walks nil into find-page-links/the AST
  parser (untested territory), and even where that survived,
  DataScript's map-form transact treats a nil-valued attribute as
  \"nothing to assert,\" not a retraction, so it would silently no-op
  rather than actually clear anything. Lives here rather than
  query.shared (which requires athens.views.blocks.editor) for the same
  no-editor-dependency reason as this whole namespace - Board/Task's own
  madlibs backspace-to-clear handling needs to call this from their
  handlers.cljs, which can't depend on anything editor.cljs-adjacent.

  Only call this once you already know the property has a real value set
  (e.g. it differs from whatever default your own caller falls back to) -
  it assumes prop-uid resolves to a real, existing property block, not
  \"unset, needs creating.\""
  [prefix uid key]
  (let [namespaced-key (str prefix key)]
    (rf/dispatch [:graph/update-in [:block/uid uid] [namespaced-key]
                  (fn [db prop-uid]
                    [(graph-ops/build-block-remove-op db prop-uid)])])))


(defn delete-block-via-backspace!
  "Shared shape of \"Backspace deletes this block, but only if it has no
  REAL children\" - common-db/get-children-uids (real children only), NOT
  common-db/sorted-prop+children-uids (which folds a block's *property*
  children in too - correct for rendering/drag-and-drop, wrong here: a
  property-bearing block, a Task or a Board, would always look like it
  \"has children\" and never qualify for deletion). Originally
  athens.types.tasks.handlers/delete-task-via-backspace!'s own body,
  extracted once Board needed the exact same shape for its madlibs
  config-sentence's own backspace-to-delete.

  op-type tags the composite-op for whichever caller (e.g.
  :task/backspace-delete, :board/backspace-delete) - purely for
  op-log/debugging legibility, no behavioral effect."
  [op-type block-uid]
  (let [db            @db/dsdb
        real-children (common-db/get-children-uids db [:block/uid block-uid])]
    (when (empty? real-children)
      (let [prev-uid (db/prev-block-uid block-uid)]
        (rf/dispatch-sync [:resolve-transact-forward
                           (->> [(graph-ops/build-block-remove-op db block-uid)]
                                (composite-ops/make-consequence-op {:op/type op-type})
                                common-events/build-atomic-event)])
        (when prev-uid
          (rf/dispatch-sync [:editing/uid prev-uid]))))))
