(ns athens.views.blocks.reactions
  (:require
    ["/components/utils/SimpleTooltip" :refer [SimpleTooltip]]
    ["@chakra-ui/react" :refer [Box
                                VStack
                                HStack
                                MenuItem
                                MenuItemGroup
                                MenuItemGroupLabel
                                Text]]
    [athens.common-db                          :as common-db]
    [athens.common-events.graph.ops            :as graph-ops]
    [athens.db                                 :as db]
    [re-frame.core                             :as rf]
    [reagent.core :as r]))


(def common-reactions ["👍" "👎" "❤️" "🔥" "😂" "😲" "😢" "😡"])


;; Permission model: `user-id` is the caller's real, authenticated
;; :user/uid (see core.cljs's/inline.cljs's callers, which read it from
;; :auth/current-user - accounts are mandatory as of this session's
;; identity work, so there's no presence-username/anonymous-mode identity
;; to fall back to anymore). Every :op/atomic event this dispatches is
;; also durably, server-side stamped with the sender's own resolved
;; :user/uid regardless of what's in this path (web.datascript/
;; atomic-op-handler), so the *audit trail* for who reacted is trustworthy
;; even if a crafted client lied about the path's user-id segment.
;;
;; What's NOT checked: unlike comments (web.datascript/authorized?, added
;; alongside this), nothing server-side verifies that this op's *target*
;; user-id (the path segment, not the audit-trail stamp) matches the
;; sender's own uid - a crafted event could still add/remove another
;; user's reaction. Comments could get this check cheaply because a
;; comment op's top-level :op/type is a plain :block/save/:block/remove
;; targeting a block tagged :entity/type "[[athens/comment]]". Reactions
;; don't have either property: toggle-reaction dispatches through
;; :graph/update-in, which wraps the actual save/remove inside a
;; :composite/consequence - authorized? would need to unwrap composite
;; ops generally to see it - and a reaction leaf node carries no
;; :entity/type marker to identify it by; it would have to be recognized
;; by path shape (:reactions -> emoji -> user-id) instead. Real, separate
;; work, deliberately not done here - tracked as a follow-up alongside
;; the same gap for task assignment.
(defn toggle-reaction
  "Toggle reaction on block uid. Cleans up when toggling the last one off.
  Stores emojis in the [:reactions/emojis reaction user-id] property path."
  [id reaction user-id]
  (rf/dispatch [:graph/update-in id [":reactions" reaction user-id]
                (fn [db user-reaction-uid]
                  (let [user-reacted?       (common-db/block-exists? db [:block/uid user-reaction-uid])
                        reaction            (when user-reacted?
                                              (->> [:block/uid user-reaction-uid]
                                                   (common-db/get-parent-eid db)
                                                   (common-db/get-block db)))
                        reactions           (when reaction
                                              (->> (:db/id reaction)
                                                   (common-db/get-parent-eid db)
                                                   (common-db/get-block db)))
                        last-user-reaction? (= 1 (count (-> reaction :block/properties)))
                        last-reaction?      (= 1 (count (-> reactions :block/properties)))]
                    [(cond
                       ;; This reaction doesn't exist yet, so we add it.
                       (not user-reacted?)
                       (graph-ops/build-block-save-op db user-reaction-uid "")

                       ;; This was the last of all reactions, remove the reactions property
                       ;; on the parent.
                       (and last-user-reaction? last-reaction?)
                       (graph-ops/build-block-remove-op @db/dsdb (:block/uid reactions))

                       ;; This was the last user reaction of this type, but not the last
                       ;; of all reactions. Remove reaction block.
                       last-user-reaction?
                       (graph-ops/build-block-remove-op @db/dsdb (:block/uid reaction))

                       ;; Just remove this particular user reaction.
                       :else
                       (graph-ops/build-block-remove-op @db/dsdb user-reaction-uid))]))]))


(defn- display-name-for
  "Resolves a stored reaction user-id (a real :user/uid, see toggle-reaction's
  permission-model comment above) to a human-readable name for display -
  the id itself is meaningless to show a viewer directly. Falls back to the
  raw id for any account no longer in the directory (e.g. revoked) rather
  than showing nothing."
  [directory-by-uid user-id]
  (or (get directory-by-uid user-id) user-id))


(defn props->reactions
  [props]
  (let [directory-by-uid (into {}
                               (map (juxt :user/uid :user/display-name))
                               @(rf/subscribe [:users/directory]))]
    (->> (get props ":reactions")
         :block/properties
         (map (fn [[k {props :block/properties}]]
                (let [user-ids (->> props
                                    (map (fn [[user-id block]]
                                           [(-> block :block/edits last :event/time :time/ts)
                                            user-id]))
                                    (sort-by first)
                                    (mapv second))]
                  [k user-ids (mapv (partial display-name-for directory-by-uid) user-ids)])))
         (sort-by first)
         (into []))))


(defn reactions-menu-list-item
  [props]
  (let [{:keys [icon fn command]} props]
    [:> Box {:display "inline-flex" :flex 1}
     [:> SimpleTooltip {:label (r/as-element [:> VStack {:align "center"}
                                              [:> Text "React with '" icon "'"]
                                              (when command [:> Text command])])}
      [:> MenuItem {:value icon :justifyContent "center" :on-click #(fn)} icon]]]))


(defn reactions-menu-list
  [uid user-id]
  [:> MenuItemGroup
   [:> MenuItemGroupLabel "Add reaction"]
   [:> HStack {:gap 0 :justifyContent "stretch"}
    (for [reaction-icon common-reactions]
      ^{:key reaction-icon}
      [reactions-menu-list-item {:icon reaction-icon :fn #(toggle-reaction uid reaction-icon user-id)}])]])
