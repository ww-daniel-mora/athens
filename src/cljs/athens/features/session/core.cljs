(ns athens.features.session.core
  "What the server said about who is here: the account that is signed in, the services
  that this Athens has, and the parts that are switched on.

  An account is a map with `:user/uid`, `:user/display-name`, `:user/email`, and three
  keywords. `:user/role` is `:admin` or `:member`, `:user/auth-method` is `:password` or
  `:oidc`, and `:user/status` is the state of the account. `:user/admin-by-group` is true
  when a group of single sign-on makes them an admin.

  A service is one of `:single-sign-on`, `:groups`, `:directory`, `:sign-up`, `:email`,
  `:dictation`, `:search-by-meaning`, `:text-cleanup`, `:page-suggestions` and `:ask`. `:groups`
  are those of single sign-on or of a directory. With `:directory`, the server knows all groups,
  also those that nobody here is in. With `:sign-up`, everyone whom single sign-on lets in gets an account
  when they first sign in.

  The parts are a map from `:queries`, `:reactions`, `:notifications`, `:properties`,
  `:cover-photo` and `:comments` to whether that part is on.

  Call `me`, `can?` and `parts` without the app state in a view, which updates when the
  answer changes. Give them the app state in other code, such as an event handler."
  (:require
    [athens.lib.wire.core :as wire]
    [re-frame.core        :as rf]))


;; Questions

(rf/reg-sub ::status (fn [db _] (::status db :checking)))


(defn status
  "Returns `:checking` while the browser asks who is signed in, then `:signed-in` or
  `:signed-out`. Takes the app state. Without it, a view that calls this updates when the
  answer changes."
  ([]
   @(rf/subscribe [::status]))
  ([db]
   (::status db :checking)))


(rf/reg-sub ::me (fn [db _] (::account db)))


(defn me
  "Returns the account that is signed in, or nil when nobody signed in. After `ended`, it
  still returns the account that was signed in."
  ([]
   @(rf/subscribe [::me]))
  ([db]
   (::account db)))


(rf/reg-sub
  ::admin?
  :<- [::me]
  (fn [account _]
    (= :admin (:user/role account))))


(defn admin?
  "Checks whether the account of `me` is an admin. A view that calls this updates when
  the answer changes."
  []
  @(rf/subscribe [::admin?]))


(rf/reg-sub
  ::can?
  (fn [db [_ service]]
    (boolean (get (::services db) service))))


(defn can?
  "Checks whether this Athens has the service `service`. Returns false before the server
  has said, and for a name that is no service."
  ([service]
   @(rf/subscribe [::can? service]))
  ([db service]
   (boolean (get (::services db) service))))


(rf/reg-sub ::who-answers (fn [db _] (:ask (::services db))))


(defn who-answers
  "Returns who answers questions about the notes, or nil when nobody does. It is a map with
  the name of the language model at `:model`, and the name of the computer that it runs on
  at `:host`. A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::who-answers]))


(rf/reg-sub ::parts (fn [db _] (::parts db)))


(defn parts
  "Returns the parts and whether each is on, or nil before the server has said."
  ([]
   @(rf/subscribe [::parts]))
  ([db]
   (::parts db)))


;; What the server sends

(defn read-account
  "Returns the account that the server sends as `json`."
  [json]
  (reduce (fn [account k]
            (cond-> account (get account k) (update k keyword)))
          (wire/internal "user" json)
          [:user/role :user/status :user/auth-method]))


(defn read-answer
  "Returns the answer of the server to who is signed in, for `signed-in`. `json` is the
  answer as the server sends it."
  [json]
  (assoc (wire/internal json) :user (read-account (:user json))))


;; What the server said. Each takes the app state, returns it, and leaves the rest of it
;; alone.

(defn- with-services
  [db services]
  (update db ::services merge services))


(defn signed-in
  "Returns the app state with someone signed in. `answer` is what `read-answer` returns:
  the account as `:user`, the parts as `:instance-features`, and for each service whether
  it is there, as `:oidc-enabled`, `:groups-enabled`, `:directory-enabled`, `:sign-up-enabled`,
  `:smtp-enabled`, `:transcription-enabled`, `:search-by-meaning-enabled`, `:text-cleanup-enabled` and
  `:page-suggestions-enabled`. `:ask` is what `who-answers` returns.
  It replaces all that the server said before."
  [db {:keys [user instance-features oidc-enabled groups-enabled directory-enabled sign-up-enabled smtp-enabled transcription-enabled
              search-by-meaning-enabled text-cleanup-enabled page-suggestions-enabled ask]}]
  (-> db
      (assoc ::status :signed-in
             ::account user
             ::parts instance-features)
      (with-services {:single-sign-on    oidc-enabled
                      :groups            groups-enabled
                      :directory         directory-enabled
                      :sign-up           sign-up-enabled
                      :email             smtp-enabled
                      :dictation         transcription-enabled
                      :search-by-meaning search-by-meaning-enabled
                      :text-cleanup      text-cleanup-enabled
                      :page-suggestions  page-suggestions-enabled
                      :ask               ask})))


(defn signed-out
  "Returns the app state for a browser where the server says that nobody is signed in.
  `refusal` is that answer. Its `:oidc-enabled` and `:smtp-enabled` say whether single
  sign-on and email are there. The account and the parts stay as they were."
  [db {:keys [oidc-enabled smtp-enabled]}]
  (-> db
      (assoc ::status :signed-out)
      (with-services {:single-sign-on oidc-enabled
                      :email          smtp-enabled})))


(defn ended
  "Returns the app state after the server stopped accepting the login. The status is
  `:signed-out`. The account stays, so that the browser can keep the edits of that
  person."
  [db]
  (assoc db ::status :signed-out))


(defn logged-out
  "Returns the app state after someone logged out. The status is `:signed-out` and there
  is no account."
  [db]
  (-> db
      (dissoc ::account)
      (assoc ::status :signed-out)))


(defn account-changed
  "Returns the app state with `account` as the account that is signed in."
  [db account]
  (assoc db ::account account))


(defn parts-changed
  "Returns the app state with `parts` as the parts."
  [db parts]
  (assoc db ::parts parts))
