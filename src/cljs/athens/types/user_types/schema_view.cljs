(ns athens.types.user-types.schema-view
  "The type section shown at the top of a type page: the type's
  properties in tab-through order, each with its kind, a toggle for
  whether the creation tab-through visits it, and a remove action; plus
  a picker to add a property (any page title, or a new one)."
  (:require
    ["/components/Block/EnumPicker" :refer [EnumPicker]]
    ["/components/Icons/Icons"      :refer [XmarkIcon]]
    ["@chakra-ui/react"             :refer [Badge Box Button HStack IconButton Text VStack]]
    [athens.reactive                :as reactive]
    [athens.router                  :as router]
    [athens.types.properties.kinds  :as kinds]
    [athens.types.user-types.db     :as types-db]
    [athens.types.user-types.handlers :as handlers]))


(defn- property-row
  [{:keys [key uid skip-creation?]}]
  (let [kind (kinds/property-kind-reactive key)]
    [:> HStack {:gap 2 :className "type-property-row"}
     [:> Button {:size "xs" :variant "ghost" :onClick #(router/navigate-page key %)} key]
     [:> Badge {:size "sm" :variant "subtle" :color "foreground.secondary"} (kinds/kind-labels kind)]
     [:> Button {:size     "xs"
                 :variant  "ghost"
                 :color    "foreground.secondary"
                 :title    "Whether creating a block of this type tabs through this property"
                 :onClick  #(handlers/set-skip-creation! uid (not skip-creation?))}
      (if skip-creation? "Skipped when creating" "Asked when creating")]
     [:> IconButton {:size       "xs"
                     :variant    "ghost"
                     :aria-label (str "Remove " key " from this type")
                     :onClick    #(handlers/remove-type-property! uid)}
      [:> XmarkIcon]]]))


(defn type-schema-el
  [title]
  (let [type-props (types-db/type-properties-reactive title)
        listed     (set (map :key type-props))]
    [:> VStack {:align "stretch" :gap 1 :py 2 :className "type-schema"}
     [:> HStack {:gap 2}
      [:> Text {:textStyle "overline" :color "foreground.secondary"} "Type"]
      [:> Text {:fontSize "sm" :color "foreground.secondary"}
       (str "Type /" title " in any block to make one.")]]
     (if (seq type-props)
       (for [entry type-props]
         ^{:key (:uid entry)} [property-row entry])
       [:> Text {:fontSize "sm" :color "foreground.secondary"} "No properties yet."])
     [:> Box {:maxWidth "24ch"}
      [:> EnumPicker {:value            ""
                      :options          (vec (remove listed (reactive/get-reactive-page-titles)))
                      :placeholder      "Add a property…"
                      :onSelectExisting #(handlers/add-type-property! title %)
                      :onCreateNew      #(handlers/add-type-property! title %)}]]]))
