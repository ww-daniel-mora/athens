(ns ^:no-doc athens.features.graphs.view
  "The graph's name in the toolbar with the menu to go to another one, the form for a
  graph, and what shows in place of a graph that is closed. Only the page frame uses this."
  (:require
    ["/components/Empty/Empty" :refer [Empty EmptyMessage EmptyTitle]]
    ["/components/Graphs/GraphForm" :refer [GraphForm]]
    ["/components/Graphs/GraphSwitcher" :refer [GraphSwitcher]]
    ["@chakra-ui/react" :refer [Button Center]]
    [athens.features.graphs.core :as graphs]))


(defn switcher
  []
  (let [all  (graphs/all)
        here (some #(when (:here? %) %) all)]
    (when here
      [:> GraphSwitcher
       {:graphs     (clj->js (map #(select-keys % [:uid :name :color :people :address :here?]) all))
        :onOpen     graphs/open!
        :onNew      #(graphs/show-form! :new)
        :onSettings #(graphs/show-form! (:uid here))}])))


(defn form
  []
  (let [about (graphs/form)
        {:keys [role names color] graph-name :name} (when (map? about) about)]
    [:> GraphForm
     {:open     (some? about)
      :isNew    (= :new about)
      :name     (or graph-name "")
      :color    (name (or color (first graphs/colors)))
      :colors   (clj->js graphs/colors)
      :people   (clj->js (vec names))
      :readOnly (= :member role)
      :onSave   (fn [new-name new-color] (graphs/save! {:name new-name :color new-color}))
      :onClose  #(graphs/show-form! nil)}]))


(defn closed
  []
  [:> Center {:height "var(--app-height)"}
   [:> Empty
    [:> EmptyTitle "This graph is not open to you"]
    [:> EmptyMessage "It is not there, or you are not in it."]
    [:> Button {:mt 4 :onClick #(graphs/open! "/")} "Go to your graphs"]]])
