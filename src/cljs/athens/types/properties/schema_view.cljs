(ns athens.types.properties.schema-view
  "The property-definition controls shown in a page's Properties panel:
  what kind of property this page's title is, and - for choice
  properties - which value means complete (the one a typed block's
  checkbox toggles to). Choice values themselves are the page's
  :property/enum children, edited like any other blocks."
  (:require
    ["/components/Block/EnumPicker" :refer [EnumPicker]]
    ["@chakra-ui/react"             :refer [Field HStack]]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.types.properties.kinds  :as kinds]
    [clojure.set                    :as set]
    [re-frame.core                  :as rf]))


(def ^:private no-complete "None")


(defn- set-kind!
  [title kind]
  (rf/dispatch [:graph/update-in [:node/title title] [kinds/kind-key]
                (fn [db uid] [(graph-ops/build-block-save-op db uid kind)])]))


(defn- set-complete-choice!
  "Marks the choice with `uid` complete and unmarks every other one (nil
  unmarks all)."
  [choices uid]
  (doseq [{other :uid :keys [complete?]} choices]
    (cond
      (= other uid)
      (when-not complete?
        (rf/dispatch [:graph/update-in [:block/uid other] [kinds/complete-key]
                      (fn [db prop-uid] [(graph-ops/build-block-save-op db prop-uid "true")])]))

      complete?
      (rf/dispatch [:graph/update-in [:block/uid other] [kinds/complete-key]
                    (fn [db prop-uid] [(graph-ops/build-block-remove-op db prop-uid)])]))))


(defn property-schema-el
  [title]
  (let [kind        (kinds/property-kind-reactive title)
        label->kind (set/map-invert kinds/kind-labels)
        choices     (when (= kind "choice") (kinds/choice-values-reactive title))
        done-label  (or (some #(when (:complete? %) (:label %)) choices) no-complete)]
    [:> HStack {:gap 4 :flexWrap "wrap" :align "flex-end"}
     [:> (.-Root Field) {:width "auto"}
      [:> (.-Label Field) "Property kind"]
      [:> EnumPicker {:value            (kinds/kind-labels kind)
                      :options          (mapv kinds/kind-labels kinds/KINDS)
                      :creatable        false
                      :onSelectExisting #(when-let [k (label->kind %)]
                                           (when (not= k kind) (set-kind! title k)))}]]
     (when (= kind "choice")
       [:> (.-Root Field) {:width "auto"}
        [:> (.-Label Field) "Complete value"]
        [:> EnumPicker {:value            done-label
                        :options          (into [no-complete] (map :label) choices)
                        :creatable        false
                        :onSelectExisting (fn [picked]
                                            (set-complete-choice!
                                              choices
                                              (some #(when (= picked (:label %)) (:uid %)) choices)))}]])]))
