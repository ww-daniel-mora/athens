(ns ^:no-doc athens.features.server-settings.view
  "What the sections of the server in Settings draw."
  (:require
    ["/components/Confirmation/Confirmation" :refer [Confirmation]]
    ["/components/Icons/Icons" :refer [ArrowAngleUpLeftIcon PlusIcon]]
    ["/components/SettingsShell/ProviderForm" :refer [ProviderForm]]
    ["/components/SettingsShell/SavedInput" :refer [SavedInput]]
    ["/components/utils/SimpleSwitch" :refer [SimpleSwitch]]
    ["@chakra-ui/react" :refer [Box Button Field Flex Grid IconButton Link NativeSelectField NativeSelectIndicator NativeSelectRoot Text]]
    [athens.features.server-settings.impl.events :as events]
    [athens.features.session.core                :as session]
    [athens.lib.settings-card.core               :as settings-card]
    [athens.lib.wire.core                        :as wire]
    [clojure.string                              :as string]
    [re-frame.core                               :refer [dispatch subscribe]]
    [reagent.core                                :as r]))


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
  "For what the configuration decides alone, and has no field here."
  []
  [settings-card/card {}
   [:> Link {:href guide :target "_blank" :rel "noreferrer" :fontSize "sm" :alignSelf "flex-start" :color "link" :textDecoration "underline"}
    "How to change these"]])


(defn- off
  []
  [status-pill {:label "Off"}])


(defn- wire-name
  "The name that the API has for a setting."
  [setting]
  (name (first (keys (wire/public {setting nil})))))


(defn- way-back
  "Draws the button that takes back what an admin changed, when they did."
  [service setting label changed]
  (when (some #{(wire-name setting)} changed)
    [:> IconButton {:aria-label (str label ": use the configured value")
                    :title      "Use the configured value"
                    :size       "sm"
                    :variant    "ghost"
                    :onClick    #(dispatch [::events/change-setup service {setting nil}])}
     [:> ArrowAngleUpLeftIcon]]))


(defn- setting-field
  "Draws a text of the setup. `props` go to the input. `:on-save` gets a new text, and
  without it that is a change over the configuration."
  [service setting label value changed & [{:keys [on-save] :as props}]]
  [:> (.-Root Field) {}
   [:> (.-Label Field) {} label]
   [:> Flex {:align "center" :gap "0.25rem" :width "100%"}
    [:> SavedInput (merge {:value  (or value "")
                           :onSave (or on-save #(dispatch [::events/change-setup service {setting %}]))}
                          (dissoc props :on-save))]
    [way-back service setting label changed]]])


(defn- secret-field
  "Draws a key or a password. The server never sends it, so the field only says that there is
  one. `address` is what it is for: with another one, the field forgets what was typed."
  [service setting label there? address changed & [props]]
  ^{:key (str address there?)}
  [setting-field service setting label "" changed
   (merge {:type "password" :autoComplete "new-password" :placeholder (if there? "Set" "None")} props)])


(defn- setting-switch
  [service setting label on? changed]
  [:> Flex {:align "center" :gap "0.25rem" :minHeight "2.25rem"}
   [:> SimpleSwitch {:isChecked (boolean on?)
                     :onChange  #(dispatch [::events/change-setup service {setting %}])}
    label]
   [way-back service setting label changed]])


(defn- setup-error
  "Says why the server refused the last change to `service`."
  [service]
  (when-some [error @(subscribe [::events/setup-error service])]
    [:> Text {:color "error" :role "alert"} error]))


(defn- state-pill
  [state]
  [status-pill {:ok?     (= "answers" state)
                :failed? (contains? failures state)
                :label   (string/capitalize (state-words state))}])


(defn- provider-name
  "What people call a provider. The one of the configuration has no name of its own."
  [{:keys [model address] provider-name :name}]
  (let [title (or provider-name (if address "Server default" "Off"))]
    (if model (str title " · " model) title)))


(defn- providers-row
  "Draws which provider of `service` is in use, and lets an admin choose another, add one or
  remove the one that they added."
  [_service _setup]
  (let [adding?   (r/atom false)
        removing? (r/atom false)]
    (fn [service {:keys [provider providers choices]}]
      (let [in-use (some #(when (= provider (:id %)) %) providers)]
        [:> Flex {:align "flex-end" :gap "0.5rem" :wrap "wrap"}
         (when (next providers)
           [:> (.-Root Field) {:flex "1 1 16rem" :width "auto" :minWidth 0}
            [:> (.-Label Field) {} "Provider"]
            [:> NativeSelectRoot {}
             (into [:> NativeSelectField {:value    (or provider "")
                                          :onChange #(dispatch [::events/change-setup service {:provider (not-empty (.. % -target -value))}])}]
                   (map (fn [{:keys [id] :as provider}] [:option {:value (or id "")} (provider-name provider)]))
                   providers)
             [:> NativeSelectIndicator]]])
         [:> Flex {:gap "0.5rem"}
          [:> Button {:onClick #(reset! adding? true)} [:> PlusIcon] "Add provider"]
          (when provider
            [:> Button {:variant "ghost" :onClick #(reset! removing? true)} "Remove"])]
         [:> ProviderForm {:open    @adding?
                           :choices (clj->js choices)
                           :onClose #(reset! adding? false)
                           :onAdd   (fn [provider]
                                      (reset! adding? false)
                                      (dispatch [::events/add-provider service (js->clj provider :keywordize-keys true)]))}]
         [:> Confirmation {:isOpen      @removing?
                           :title       (str "Remove " (:name in-use) "?")
                           :message     "Athens forgets its key."
                           :confirmText "Remove"
                           :onConfirm   #(dispatch [::events/remove-provider service provider])
                           :onClose     #(reset! removing? false)}]]))))


(defn- model-card
  "Draws a service that runs a model and can be changed here. The fields are for the provider
  in use, and are away while nothing is set."
  [title service state {:keys [model address has-key changed provider] :as setup} & more]
  (let [;; Only what is over the configuration has a way back.
        changed (when-not provider changed)
        saved   (fn [setting props]
                  (cond-> props
                    provider (assoc :on-save #(dispatch [::events/change-provider service provider {setting %}]))))]
    (into [settings-card/card {:title title}
           [state-pill state]
           [providers-row service setup]
           (when (or address model (some #{"address" "model"} changed))
             ;; A field of one provider must not go on with the text of another.
             ^{:key (str provider)}
             [:<> {}
              [setting-field service :address "Address" address changed (saved :address {:type "url" :inputMode "url"})]
              [setting-field service :model "Model" model changed (saved :model {})]
              [secret-field service :key "Key" has-key address changed (saved :key {})]])]
          (concat more [[setup-error service]]))))


(defn- service-card
  [title state {:keys [model address]} & more]
  [settings-card/card {:title title}
   (if (= "off" state)
     [off]
     [:<> {}
      [state-pill state]
      (into [facts ["Model" model] ["Address" address]] more)])])


(defn models
  "Draws the services that run a model: which model, where, and whether it answers."
  []
  [with-status
   (fn [{:keys [ai-services setup]}]
     (let [{:keys [language-model transcription embeddings]} setup
           {:keys [text-cleanup page-suggestions ask changed]} language-model]
       [:<> {}
        [model-card "Language model" :language-model (:language-model ai-services) language-model
         [:> Box {}
          (when (some? ask)
            [setting-switch :language-model :ask "Ask" ask changed])
          [setting-switch :language-model :text-cleanup "Clean up" text-cleanup changed]
          [setting-switch :language-model :page-suggestions "New pages" page-suggestions changed]]]
        [model-card "Dictation" :transcription (:transcription ai-services) transcription]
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


(defn- email-card
  [{:keys [address sender public-url username has-password changed]}]
  (let [here (.. js/window -location -origin)]
    [settings-card/card {:title "Email"}
     [status-pill (if (and address sender public-url) {:ok? true :label "On"} {:label "Off"})]
     [setting-field :email :address "Server" address changed
      {:type    "url"
       :inputMode "url"
       ;; The links in an email need an address of Athens, and the admin is at one now.
       :on-save #(dispatch [::events/change-setup :email
                            (cond-> {:address %}
                              (and (nil? public-url) (string/starts-with? here "https:")) (assoc :public-url here))])}]
     [setting-field :email :sender "Sender" sender changed]
     [setting-field :email :username "Username" username changed]
     [secret-field :email :password "Password" has-password address changed]
     [setting-field :email :public-url "Athens address" public-url changed {:type "url" :inputMode "url"}]
     [setup-error :email]]))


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
        [email-card email]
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
