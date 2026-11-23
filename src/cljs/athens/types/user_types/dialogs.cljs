(ns athens.types.user-types.dialogs
  "The \"name this type\" dialog for making a type from a block's
  properties. Mounted once at the app root, because the block menu that
  opens it unmounts as soon as an item is clicked."
  (:require
    ["/components/Confirmation/NamePrompt" :refer [NamePrompt]]
    [athens.types.user-types.handlers :as handlers]
    [re-frame.core                    :as rf]))


(rf/reg-event-db
  :user-types/prompt-type-name
  (fn [db [_ block-uid]]
    (assoc db :user-types/naming {:block-uid block-uid})))


(rf/reg-event-db
  :user-types/close-type-name
  (fn [db _]
    (dissoc db :user-types/naming)))


(rf/reg-sub
  :user-types/naming
  (fn [db _]
    (:user-types/naming db)))


(defn make-type-dialog
  []
  (let [{:keys [block-uid]} @(rf/subscribe [:user-types/naming])]
    [:> NamePrompt {:isOpen     (some? block-uid)
                    :title      "Make a type"
                    :message    "This block's properties become the type's properties, and the type gets its own slash command."
                    :label      "Type name"
                    :submitText "Make type"
                    :onSubmit   #(handlers/make-type-from-block! block-uid %)
                    :onClose    #(rf/dispatch [:user-types/close-type-name])}]))
