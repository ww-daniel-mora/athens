(ns ^:no-doc athens.features.server-settings.view
  "What the sections of the server in Settings draw."
  (:require
    ["/components/utils/SimpleSwitch" :refer [SimpleSwitch]]
    ["@chakra-ui/react" :refer [Box Field Flex Grid Link Text]]
    [athens.features.server-settings.impl.events :as events]
    [athens.features.session.core                :as session]
    [athens.lib.settings-card.core               :as settings-card]
    [clojure.string                              :as string]
    [re-frame.core                               :refer [dispatch subscribe]]))


(defn parts-card
  "Draws the switches for the parts of Athens. A switch counts for every account, so the
  card is for an admin."
  []
  (let [error (subscribe [::events/parts-error])]
    (fn []
      (let [features (session/parts)]
        [settings-card/card {:glance "Experimental"}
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


(def ^:private failures #{"noAnswer" "refusesKey"})


(defn- service-pill
  [service-name state]
  [status-pill {:ok?     (= "answers" state)
                :failed? (contains? failures state)
                :label   (str service-name " " (state-words state))}])


(defn- fact
  "A name and what the configuration says for it. Draws nothing for nil."
  [label value]
  (when (some? value)
    [:<> {}
     [:> Text {:as "dt" :color "foreground.secondary"} label]
     [:> Text {:as "dd" :margin 0 :minWidth 0 :overflowWrap "anywhere"} value]]))


(defn- facts
  "`pairs` are names, each with its value."
  [& pairs]
  (into [:> Grid {:as "dl" :margin 0 :gridTemplateColumns "minmax(6rem, 8rem) 1fr" :gap "0.4rem 1rem" :fontSize "sm"}]
        (map (fn [[label value]] [fact label value]))
        pairs))


(defn- yes-no
  [value]
  (if value "Yes" "No"))


(defn- with-status
  "Draws what `cards` gives for the status of the server. Asks for the status when it
  appears, and says why when the server refuses."
  [_cards]
  (dispatch [::events/fetch-status])
  (fn [cards]
    (let [status @(subscribe [::events/status])
          error  @(subscribe [::events/status-error])]
      [:<> {}
       (when status (cards status))
       (when error [:> Text {:color "error" :py 5} error])])))


(def ^:private guide "https://ww-daniel-mora.github.io/athens/configuration/server/")


(defn- how-to-change
  "The configuration decides, not Athens, so what these cards show has no field."
  []
  [settings-card/card {}
   [:> Link {:href guide :target "_blank" :rel "noreferrer" :fontSize "sm" :alignSelf "flex-start" :color "link" :textDecoration "underline"}
    "How to change these"]])


(defn- off
  []
  [status-pill {:label "Off"}])


(defn- service-card
  [title state {:keys [model address]} & more]
  [settings-card/card {:title title}
   (if (= "off" state)
     [off]
     [:<> {}
      [status-pill {:ok?     (= "answers" state)
                    :failed? (contains? failures state)
                    :label   (string/capitalize (state-words state))}]
      (into [facts ["Model" model] ["Address" address]] more)])])


(defn models
  "Draws the services that run a model: which model, where, and whether it answers."
  []
  [with-status
   (fn [{:keys [ai-services setup]}]
     (let [{:keys [language-model transcription embeddings]} setup
           {:keys [text-cleanup page-suggestions ask]} language-model]
       [:<> {}
        [service-card "Language model" (:language-model ai-services) language-model
         ["Ask" (yes-no ask)]
         ["Clean up" (yes-no text-cleanup)]
         ["New pages" (yes-no page-suggestions)]]
        [service-card "Dictation" (:transcription ai-services) transcription]
        [service-card "Search by meaning" (:embeddings ai-services) embeddings]
        [how-to-change]]))])


(defn sign-in
  "Draws how people get in: single sign-on, and the directory that has their accounts."
  []
  [with-status
   (fn [{{:keys [single-sign-on directory]} :setup}]
     [:<> {}
      [settings-card/card {:title "Single sign-on"}
       (if single-sign-on
         [facts
          ["Provider" (:address single-sign-on)]
          ["New people" (if (:sign-up single-sign-on) "Get an account" "Need an invite")]]
         [off])]
      [settings-card/card {:title "Directory"}
       (if directory
         [facts
          ["Kind" (string/upper-case (:kind directory))]
          ["Address" (:address directory)]]
         [off])]
      [how-to-change]])])


(defn- megabytes
  [bytes]
  (str (quot (or bytes 0) (* 1024 1024)) " MB"))


(defn storage
  "Draws where notes and files are, and where mail goes out."
  []
  [with-status
   (fn [{:keys [assets-backend upload-limit-bytes setup]}]
     (let [{:keys [files notes email encrypted]} setup]
       [:<> {}
        [settings-card/card {:title "Notes"}
         [facts
          ["Fluree" (or (:address notes) "In memory only")]
          ["Ledger" (:ledger notes)]
          ["Encrypted" (yes-no encrypted)]]]
        [settings-card/card {:title "Files"}
         [facts
          ["Kept in" (if (= "s3" assets-backend) "S3" "The server's disk")]
          ["Address" (:address files)]
          ["Bucket" (:bucket files)]
          ["Largest file" (megabytes upload-limit-bytes)]]]
        [settings-card/card {:title "Email"}
         (if email
           [facts ["Server" (:address email)] ["Sender" (:sender email)]]
           [off])]
        [how-to-change]]))])


(defn status-card
  "Draws the version, and whether each part of the server works."
  []
  [with-status
   (fn [{:keys [version metrics-enabled health ai-services]}]
     [settings-card/card {}
      [facts ["Version" version]]
      [:> Flex {:wrap "wrap" :gap "0.5rem"}
       [status-pill {:ok? (:datascript health) :label "DataScript"}]
       [status-pill {:ok? (:op-log health) :label "Change log"}]
       [status-pill {:ok? (:secure-store health) :label "SecureStore"}]
       [status-pill {:ok? metrics-enabled :label (if metrics-enabled "Metrics on" "Metrics off")}]]
      [:> Flex {:wrap "wrap" :gap "0.5rem"}
       [service-pill "Language model" (:language-model ai-services)]
       [service-pill "Dictation" (:transcription ai-services)]
       [service-pill "Search by meaning" (:embeddings ai-services)]]])])
