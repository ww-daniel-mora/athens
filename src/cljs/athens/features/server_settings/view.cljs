(ns ^:no-doc athens.features.server-settings.view
  "The cards of the parts and of the status in Settings."
  (:require
    ["/components/utils/SimpleSwitch" :refer [SimpleSwitch]]
    ["@chakra-ui/react" :refer [Box Field Flex Grid Text]]
    [athens.features.server-settings.impl.events :as events]
    [athens.features.session.core                :as session]
    [athens.lib.settings-card.core               :as settings-card]
    [re-frame.core                               :refer [dispatch subscribe]]))


(defn parts-card
  "Draws the switches for the parts of Athens. A switch counts for every account, so the
  card is for an admin."
  []
  (let [error (subscribe [::events/parts-error])]
    (fn []
      (let [features (session/parts)]
        [settings-card/card {:title "Experimental features"
                             :glance "Instance-wide"
                             :help "These apply to every account on this instance, not just yours."}
         [:> (.-Root Field)
          [:> SimpleSwitch {:isChecked (:queries features)
                            :onChange #(dispatch [::events/switch-part :queries %])}
           "Queries"]]
         [:> (.-Root Field)
          [:> SimpleSwitch {:isChecked (:reactions features)
                            :onChange #(dispatch [::events/switch-part :reactions %])}
           "Reactions"]]
         [:> (.-Root Field)
          [:> SimpleSwitch {:isChecked (:notifications features)
                            :onChange #(dispatch [::events/switch-part :notifications %])}
           "Notifications"]]
         [:> (.-Root Field)
          [:> SimpleSwitch {:isChecked (:properties features)
                            :onChange #(dispatch [::events/switch-part :properties %])}
           "Properties"]]
         [:> (.-Root Field)
          [:> SimpleSwitch {:isChecked (:cover-photo features)
                            :onChange #(dispatch [::events/switch-part :cover-photo %])}
           "Cover Photo"]]
         [:> (.-Root Field)
          [:> SimpleSwitch {:isChecked (:comments features)
                            :onChange #(dispatch [::events/switch-part :comments %])}
           "Comments"]]
         (when @error [:> Text {:color "error"} @error])]))))


(defn- status-pill
  [{:keys [ok? failed? label]}]
  [:> Flex {:align "center" :gap "0.35rem" :fontSize "xs" :fontWeight "semibold"
            :color (cond ok? "success" failed? "error" :else "foreground.secondary")}
   [:> Box {:width "0.4rem" :height "0.4rem" :borderRadius "full"
            :bg (cond ok? "success" failed? "error" :else "foreground.tertiary")}]
   label])


(def ^:private state-words
  {"answers"    "answers"
   "refusesKey" "refuses the key"
   "noAnswer"   "does not answer"
   "off"        "off"})


(defn- service-pill
  [service-name state]
  [status-pill {:ok?     (= "answers" state)
                :failed? (contains? #{"noAnswer" "refusesKey"} state)
                :label   (str service-name " " (state-words state))}])


(defn- storage-text
  "Where assets are, and how large an upload may be, in whole megabytes."
  [backend limit-bytes]
  (str (name (or backend "disk")) " · "
       (quot (or limit-bytes 0) (* 1024 1024)) " MB limit"))


(defn status-card
  "Draws the version, and what is set up and working. Asks the server for them when it
  appears."
  []
  (dispatch [::events/fetch-status])
  (fn []
    (let [{:keys [version assets-backend upload-limit-bytes oidc-enabled
                  smtp-enabled metrics-enabled health ai-services]}
          @(subscribe [::events/status])
          error @(subscribe [::events/status-error])]
      [settings-card/card {:title "Instance"
                           :glance "Status & environment"}
       [:> Grid {:gridTemplateColumns "1fr 1fr" :gap "0.75rem 1.5rem"}
        [:> Box
         [:> Text {:textStyle "overline" :color "foreground.secondary"} "Version"]
         [:> Text {:fontSize "sm" :fontFamily "mono"} version]]
        [:> Box
         [:> Text {:textStyle "overline" :color "foreground.secondary"} "Assets storage"]
         [:> Text {:fontSize "sm" :fontFamily "mono"}
          (storage-text assets-backend upload-limit-bytes)]]]
       [:> Flex {:wrap "wrap" :gap "0.5rem"}
        [status-pill {:ok? oidc-enabled :label (if oidc-enabled "OIDC on" "OIDC off")}]
        [status-pill {:ok? smtp-enabled :label (if smtp-enabled "SMTP configured" "SMTP not configured")}]
        [status-pill {:ok? metrics-enabled :label (if metrics-enabled "Metrics on" "Metrics off")}]
        [status-pill {:ok? (:datascript health) :label "DataScript"}]
        [status-pill {:ok? (:op-log health) :label "Change log"}]
        [status-pill {:ok? (:secure-store health) :label "SecureStore"}]]
       (when ai-services
         [:> Flex {:wrap "wrap" :gap "0.5rem"}
          [service-pill "Language model" (:language-model ai-services)]
          [service-pill "Dictation" (:transcription ai-services)]
          [service-pill "Search by meaning" (:embeddings ai-services)]])
       (when error [:> Text {:color "error"} error])])))
