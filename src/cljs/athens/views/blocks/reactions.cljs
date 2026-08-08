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
;; This op's *target* user-id (the path segment, not the audit-trail
;; stamp) is also independently verified server-side against the sender,
;; both adding and removing (web.datascript/authorized?, via
;; reaction-authorized?) - a crafted event can no longer add/remove
;; another user's reaction. The check recognizes a reaction leaf by path
;; shape (:reactions -> emoji -> user-id, via property-key ancestry) since
;; unlike comments, a reaction op is always :graph/update-in-composite-
;; wrapped and carries no :entity/type marker of its own; authorized?
;; flattens composites via graph-ops/extract-atomics before checking, so
;; this works regardless of nesting.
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
