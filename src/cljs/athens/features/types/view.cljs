(ns ^:no-doc athens.features.types.view
  "The dialog that asks for the name of a new type."
  (:require
    ["/components/Confirmation/NamePrompt" :refer [NamePrompt]]
    [athens.features.types.impl.handlers :as handlers]
    [athens.features.types.impl.naming   :as naming]
    [re-frame.core                       :as rf]))


(defn make-type-dialog
  "Draws the dialog. It is open after the menu entry of a block asked for a type."
  []
  (let [{:keys [block-uid]} @(rf/subscribe [::naming/prompted])]
    [:> NamePrompt {:isOpen     (some? block-uid)
                    :title      "Make a type"
                    :message    "This block's properties become the type's properties, and the type gets its own slash command."
                    :label      "Type name"
                    :submitText "Make type"
                    :onSubmit   #(handlers/make-type-from-block! block-uid %)
                    :onClose    #(rf/dispatch [::naming/close])}]))
