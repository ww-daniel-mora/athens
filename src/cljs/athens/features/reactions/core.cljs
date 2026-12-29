(ns athens.features.reactions.core
  "Reactions: the emoji that people put on a block or a comment. A comment is a
  block too.

  The graph has them in the property `:reactions` of the block. That property has
  one property for each emoji, and each of those one for the `:user/uid` of each
  person who put it there. These names are stored, and the server reads them: it
  lets a person add or remove only their own reaction.

  `shown` and `menu` are views, so use each as `[shown uid properties]` or
  `[menu uid]`."
  (:require
    ["/components/Reactions/Reactions" :refer [Reactions]]
    ["/components/utils/SimpleTooltip" :refer [SimpleTooltip]]
    ["@chakra-ui/react" :refer [Box
                                VStack
                                HStack
                                MenuItem
                                MenuItemGroup
                                MenuItemGroupLabel
                                Text]]
    [athens.common-db               :as common-db]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.db                      :as db]
    [athens.features.session.core   :as session]
    [re-frame.core                  :as rf]
    [reagent.core                   :as r]))


(def ^:private choices ["👍" "👎" "❤️" "🔥" "😂" "😲" "😢" "😡"])


(defn- signed-in
  []
  (:user/uid (session/me)))


(defn- toggle!
  "Adds the reaction of this person to the block `uid`, or removes it, together with
  what is empty after that."
  [uid reaction user-id]
  (rf/dispatch [:graph/update-in [:block/uid uid] [":reactions" reaction user-id]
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


(defn- reactions-of
  "Each emoji of a block with the accounts that put it there, the first to react
  first, and their names. An account that is not in the list has its uid as its
  name."
  [properties]
  (let [names (into {}
                    (map (juxt :user/uid :user/display-name))
                    @(rf/subscribe [:users/directory]))]
    (->> (get properties ":reactions")
         :block/properties
         (map (fn [[emoji {people :block/properties}]]
                (let [user-ids (->> people
                                    (map (fn [[user-id block]]
                                           [(-> block :block/edits last :event/time :time/ts)
                                            user-id]))
                                    (sort-by first)
                                    (mapv second))]
                  [emoji user-ids (mapv #(or (get names %) %) user-ids)])))
         (sort-by first)
         (into []))))


(defn shown
  "Draws the reactions of the block or comment `uid`. `properties` are its
  properties, as `athens.features.graph.core` gives them. Each emoji shows how many
  people reacted with it, and names them. The emoji come in the order of their
  characters, the names with the first to react first. An account that is not in
  the list shows by its uid. A tap on an emoji adds or removes your own,
  and a picker adds any other emoji. Draws nothing when there are no reactions, or
  when this Athens has reactions off."
  [uid properties]
  (when (:reactions @(rf/subscribe [:feature-flags]))
    [:> Reactions {:reactions        (clj->js (reactions-of properties))
                   :currentUser      (signed-in)
                   :onToggleReaction (partial toggle! uid)}]))


(defn- choice
  [icon on-choose]
  [:> Box {:display "inline-flex" :flex 1}
   [:> SimpleTooltip {:label (r/as-element [:> VStack {:align "center"}
                                            [:> Text "React with '" icon "'"]])}
    [:> MenuItem {:value icon :justifyContent "center" :on-click #(on-choose)} icon]]])


(defn menu
  "Draws the choice of reactions for a menu of the block or comment `uid`, under
  the heading \"Add reaction\". A choice adds your reaction, or removes it when you
  have it. Draws nothing when this Athens has reactions off."
  [uid]
  (let [user-id (signed-in)]
    (when (:reactions @(rf/subscribe [:feature-flags]))
      [:> MenuItemGroup
       [:> MenuItemGroupLabel "Add reaction"]
       [:> HStack {:gap 0 :justifyContent "stretch"}
        (for [icon choices]
          ^{:key icon}
          [choice icon #(toggle! uid icon user-id)])]])))
