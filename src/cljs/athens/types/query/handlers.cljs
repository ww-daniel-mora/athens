(ns athens.types.query.handlers
  "Graph-write logic for Queries, kept free of any UI/editor dependency -
  deliberately separate from athens.types.query.shared (which requires
  athens.views.blocks.editor for title-editor) so that
  athens.views.blocks.textarea-keydown (itself required BY editor.cljs)
  can call convert-block-to-query! below without a circular require.
  Mirrors the same split athens.types.tasks.handlers already uses for the
  identical reason."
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
