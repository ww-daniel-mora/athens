(ns ^:no-doc athens.features.my-tokens.view
  "The card of your API tokens in Settings."
  (:require
    ["/timeAgo.js" :refer [timeAgo]]
    ["@chakra-ui/react" :refer [Box Button Flex Input NativeSelectField
                                NativeSelectIndicator NativeSelectRoot Text]]
    [athens.features.my-tokens.impl.events :as events]
    [athens.lib.settings-card.core         :as settings-card]
    [athens.util                           :as util]
    [re-frame.core                         :refer [dispatch subscribe]]
    [reagent.core                          :as r]))


(def ^:private access-names
  {:read "read" :write "read and write"})


(defn- token-row
  [{:token/keys [uid prefix display-name access status last-used-at]}]
  [:> Flex {:key uid :gap 2 :align "center" :py 1 :wrap "wrap"}
   [:> Text {:flex "1 1 8rem" :minWidth "6rem" :truncate true} (or display-name prefix)]
   [:> Text {:flexShrink 0 :truncate true :color "foreground.secondary" :fontFamily "mono"} prefix]
   [:> Text {:flexShrink 0 :color "foreground.secondary"} (access-names access)]
   [:> Text {:flexShrink 0 :color "foreground.secondary"} (name status)]
   [:> Text {:flexShrink 0 :color "foreground.secondary"} (if last-used-at (str "Last used: " (timeAgo last-used-at)) "Never used")]
   (when-not (= status :revoked)
     [:> Button {:size "sm" :flexShrink 0 :onClick #(dispatch [::events/revoke uid])} "Revoke"])])


(defn- create-token-form
  []
  (let [display-name (r/atom "")
        access       (r/atom :read)]
    (fn []
      [:> Flex {:gap 2 :align "center" :wrap "wrap"}
       [:> Input {:placeholder "Name"
                  :enterKeyHint "done"
                  :width       "16rem"
                  :value       @display-name
                  :onChange    #(reset! display-name (.. % -target -value))}]
       [:> NativeSelectRoot {:width "10rem"}
        (into [:> NativeSelectField {:aria-label "What the token may do"
                                     :value      (name @access)
                                     :onChange   #(reset! access (keyword (.. % -target -value)))}]
              (map (fn [[access title]] [:option {:value (name access)} title]))
              access-names)
        [:> NativeSelectIndicator]]
       [:> Button {:onClick #(dispatch [::events/create @display-name @access])} "Create Token"]])))


(defn- copy-token-to-clipboard
  [value]
  (util/copy-to-clipboard! value)
  (util/toast (clj->js {:status "info" :position "top-right" :title "Token copied to clipboard"})))


(defn- just-created-token-comp
  [{:token/keys [value]}]
  [:> Box {:p 3 :borderRadius "md" :border "1px solid" :borderColor "separator.divider"}
   [:> Text {:fontWeight "medium" :mb 1} "Copy it now. It is shown once."]
   [:> Text {:fontFamily "mono" :fontSize "sm" :userSelect "all" :wordBreak "break-all" :mb 2} value]
   [:> Flex {:gap 2}
    [:> Button {:size "sm" :onClick #(copy-token-to-clipboard value)} "Copy"]
    [:> Button {:size "sm" :variant "ghost" :onClick #(dispatch [::events/dismiss-new-token])} "Dismiss"]]])


(defn card
  "Draws your tokens in Settings. A new token is shown once: the server does not say it
  again, and the card shows it until it is dismissed."
  []
  (dispatch [::events/fetch])
  (fn []
    (let [tokens       (subscribe [::events/tokens])
          error        (subscribe [::events/error])
          just-created (subscribe [::events/new-token])]
      [settings-card/card {:title "Tokens"
                           :glance (let [n (count @tokens)] (str n (if (= 1 n) " token" " tokens")))
                           :help "Treat a token like a password."}
       (when @just-created [just-created-token-comp @just-created])
       [create-token-form]
       (when @error [:> Text {:color "error"} @error])
       (into [:> Box] (map (fn [t] ^{:key (:token/uid t)} [token-row t]) @tokens))])))
