(ns ^:no-doc athens.features.graphs.view
  "The graph's name in the toolbar with the menu to go to another one, the form for a
  new graph, what shows in place of a graph that is closed, and the cards in Settings. Only
  the page frame uses this."
  (:require
    ["/components/Empty/Empty" :refer [Empty EmptyMessage EmptyTitle]]
    ["/components/Graphs/GraphAgents" :refer [GraphAgents]]
    ["/components/Graphs/GraphDeletion" :refer [GraphDeletion]]
    ["/components/Graphs/GraphForm" :refer [GraphForm]]
    ["/components/Graphs/GraphGroups" :refer [GraphGroups]]
    ["/components/Graphs/GraphLook" :refer [GraphLook]]
    ["/components/Graphs/GraphPeople" :refer [GraphPeople]]
    ["/components/Graphs/GraphSwitcher" :refer [GraphSwitcher]]
    ["/components/Graphs/GraphTile" :refer [GraphTile]]
    ["/components/Icons/Icons" :refer [LockIcon]]
    ["@chakra-ui/react" :refer [Box Button Center Flex NativeSelectField NativeSelectIndicator NativeSelectRoot Text]]
    [athens.features.graphs.core :as graphs]
    [athens.features.graphs.impl.sharing :as sharing]
    [athens.features.session.core :as session]
    [athens.lib.settings-card.core :as settings-card]
    [athens.util :as util]
    [clojure.string :as str]
    [re-frame.core :refer [dispatch subscribe]]))


(defn- copy!
  [text title]
  (util/copy-to-clipboard! text)
  (util/toast #js {:status "info" :position "top-right" :title title}))


(defn switcher
  "Draws the name of the open graph with its menu. `on-settings` is called to show the
  settings of the graph."
  [{:keys [on-settings]}]
  (when-some [{:keys [address] graph-name :name} (graphs/here)]
    [:> GraphSwitcher
     {:graphs     (clj->js (map #(select-keys % [:uid :name :color :people :address :here?]) (graphs/all)))
      :onLook     #(dispatch (graphs/load))
      :onOpen     graphs/open!
      :onNew      #(graphs/show-form! true)
      :onCopyLink #(copy! (str (.. js/window -location -origin) address) (str "Copied the link to " graph-name))
      :onSettings on-settings}]))


(defn form
  "Draws the form for a new graph while it is open."
  []
  [:> GraphForm
   {:open    (graphs/making?)
    :colors  (clj->js graphs/colors)
    :onMake  (fn [new-name color] (graphs/make! {:name new-name :color color}))
    :onClose #(graphs/show-form! false)}])


;; The open graph in Settings

(defn look
  "Draws the name and the color of the open graph in Settings, and for its owner how to
  delete it. The first graph, at the bare address of the server, cannot be deleted."
  []
  (dispatch [::sharing/forget])
  (fn []
    (when-some [{:keys [uid color role address everyone] graph-name :name} (graphs/here)]
      [:<>
       [settings-card/card {}
        [:> GraphLook {:name    graph-name
                       :color   (name color)
                       :colors  (clj->js graphs/colors)
                       :isOwner (= :owner role)
                       :onName  #(graphs/change! uid {:name %})
                       :onColor #(graphs/change! uid {:color %})}]]
       (when (and (= :owner role) (not= "/" address))
         [settings-card/card {}
          [:> GraphDeletion {:name       graph-name
                             :others     (count (remove :me? everyone))
                             :isDeleting (boolean @(subscribe [::sharing/deleting?]))
                             :error      @(subscribe [::sharing/error])
                             :onDelete   #(dispatch [::sharing/delete uid])}]])])))


(defn- groups-card
  "`from-all?` says whether to choose from all groups, and not from your own."
  [_ from-all?]
  (dispatch [(if from-all? ::sharing/load-all-groups ::sharing/load-my-groups)])
  (fn [{:keys [uid groups]} _]
    [settings-card/card {:title "Groups"}
     [:> GraphGroups
      (cond-> {:groups   (clj->js (vec groups))
               :mine     (clj->js @(subscribe [::sharing/my-groups]))
               :isAdmin  (session/admin?)
               :error    @(subscribe [::sharing/group-error])
               :onAdd    #(dispatch [::sharing/add-group uid %])
               :onRemove #(dispatch [::sharing/remove-group uid %])
               :onForget #(dispatch [::sharing/forget])}
        from-all? (assoc :all (clj->js @(subscribe [::sharing/all-groups]))))]]))


(defn people
  "Draws who is in the open graph in Settings. Where single sign-on or a directory says who is
  in which group, its owner also sees which groups can use it."
  []
  (dispatch [::sharing/forget])
  (fn []
    (when-some [{:keys [uid role everyone] :as graph} (graphs/here)]
      [:<>
       [settings-card/card {}
        [:> GraphPeople
         {:people   (clj->js everyone)
          :isOwner  (= :owner role)
          :error    @(subscribe [::sharing/error])
          :invite   (clj->js (dissoc @(subscribe [::sharing/invite]) :graph))
          :onAdd    #(dispatch [::sharing/add-person uid %])
          :onInvite #(dispatch [::sharing/invite])
          :onCopy   #(copy! % "Invitation link copied")
          :onRole   #(dispatch [::sharing/change-role uid %1 %2])
          :onRemove #(dispatch [::sharing/remove-person uid %])
          :onLeave  #(dispatch [::sharing/leave uid])
          :onForget #(dispatch [::sharing/forget])}]]
       (when (and (= :owner role) (session/can? :groups))
         (let [from-all? (and (session/admin?) (session/can? :directory))]
           ^{:key from-all?} [groups-card graph from-all?]))])))


(defn agents
  "Draws what your own agents may do in each of your graphs, in Settings."
  []
  (dispatch [::sharing/forget])
  (fn []
    [settings-card/card
     {:title "What your agents may do"}
     [:> GraphAgents {:graphs   (clj->js (map #(select-keys % [:uid :name :color :agents]) (graphs/all)))
                      :onChange #(dispatch [::sharing/let-agents %1 %2])}]
     (when-some [error @(subscribe [::sharing/error])]
       [:> Text {:color "error" :role "alert"} error])]))


(defn- closed-page
  [title message button on-click]
  [:> Center {:height "var(--app-height)"}
   [:> Empty
    [:> EmptyTitle title]
    [:> EmptyMessage message]
    [:> Button {:mt 4 :onClick on-click} button]]])


(defn closed
  []
  (if (empty? (graphs/all))
    [closed-page "You are not in a graph" "Make one of your own, or ask an owner to add you to theirs."
     "New graph" #(graphs/show-form! true)]
    [closed-page "This graph is not open to you" "It is not there, or you are not in it."
     "Go to your graphs" #(graphs/open! "/")]))


;; For an admin

(defn- choose-owner
  [{:keys [uid] graph-name :name}]
  [:> NativeSelectRoot {:width "11rem" :flexShrink 0}
   [:> NativeSelectField {:aria-label (str "Owner of " graph-name)
                          :value      ""
                          :onChange   #(dispatch [::sharing/name-owner uid (.. % -target -value)])}
    [:option {:value "" :disabled true} "Choose an owner"]
    (for [{:user/keys [uid display-name]} @(subscribe [::sharing/accounts])]
      ^{:key uid} [:option {:value uid} display-name])]
   [:> NativeSelectIndicator]])


(defn- graph-row
  [{:keys [uid color owners blocks] graph-name :name :as graph}]
  [:> Flex {:align "center" :gap 3 :py 1 :wrap "wrap"}
   [:> GraphTile {:name graph-name :color (name color)}]
   [:> Box {:flex "1 1 8rem" :minWidth 0}
    [:> Text {:truncate true} graph-name]
    [:> Text {:fontSize "sm" :color "foreground.secondary" :truncate true}
     (str (if (seq owners) (str/join ", " owners) "No owner")
          (when blocks (str " · " (.toLocaleString blocks) (if (= 1 blocks) " block" " blocks"))))]]
   (when (some->> (graphs/all) (not-any? #(= uid (:uid %))))
     [:> LockIcon {:role "img" :aria-label "Not open to you" :color "foreground.secondary"}])
   (when (empty? owners)
     [choose-owner graph])])


(defn card
  "Draws the graphs of the server in Settings, for an admin: their names, owners and sizes."
  []
  (dispatch [::sharing/load-every])
  (fn []
    (let [every @(subscribe [::sharing/every])
          error @(subscribe [::sharing/every-error])]
      [settings-card/card {:glance (when every (str (count every) (if (= 1 (count every)) " graph" " graphs")))}
       (when error [:> Text {:color "error"} error])
       (into [:> Box] (map (fn [graph] ^{:key (:uid graph)} [graph-row graph]) every))])))
