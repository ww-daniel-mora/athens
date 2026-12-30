(ns ^:no-doc athens.features.provisioning.impl.people
  "The people of a directory, each of whom has an account."
  (:require
    [athens.features.accounts.core             :as accounts]
    [athens.features.api-tokens.core           :as api-tokens]
    [athens.features.graph-access.core         :as graph-access]
    [athens.features.provisioning.impl.queries :as queries]
    [athens.features.provisioning.impl.refusal :as refusal]
    [athens.features.sign-in.core              :as sign-in]
    [athens.lib.logging.core                   :as log]
    [athens.lib.sqlite.core                    :as sqlite]
    [clojure.string                            :as str]
    [next.jdbc                                 :as jdbc])
  (:import
    (java.time
      Instant)
    (java.util
      Locale)))


(defn- active?
  [row]
  (= "active" (:status row)))


(defn- provisioned?
  [row]
  (= 1 (:provisioned row)))


(defn- ->person
  [{:keys [user-uid email account-name] :as row}]
  (merge {:id         user-uid
          :email      email
          :active?    (active? row)
          :created-at (:created-at row)
          :updated-at (:updated-at row)}
         (if (provisioned? row)
           (select-keys row [:external-id :user-name :display-name :formatted-name :given-name :family-name])
           {:user-name email :display-name account-name})))


(defn- shown-name
  "The name that the account has in Athens. A directory need not give one."
  [{:keys [display-name formatted-name given-name family-name user-name]}]
  (or display-name
      formatted-name
      (not-empty (str/join " " (remove nil? [given-name family-name])))
      (first (str/split user-name #"@"))))


(defn- address
  [{:keys [email user-name]}]
  (let [found (or email user-name)]
    (when-not (str/includes? found "@")
      (refusal/fail! :invalid "Athens needs the email address of this person."))
    found))


(defn- row-of
  [source user-uid]
  (queries/person (sqlite/connectable source) {:user_uid user-uid}))


(defn all
  [store]
  (mapv ->person (queries/people (:datasource store) {})))


(defn one
  [store user-uid]
  (some-> (row-of store user-uid) ->person))


(defn- set-active!
  "Sessions from before would work again, so they end first."
  [tx user-uid to-be?]
  (if to-be?
    (when-not (accounts/active tx user-uid)
      (sign-in/end-all! tx user-uid)
      (accounts/restore! tx user-uid))
    (when (accounts/suspend! tx user-uid)
      (api-tokens/revoke-all! tx user-uid))))


(defn- save!
  [tx user-uid {:keys [external-id user-name display-name formatted-name given-name family-name active?] :as person}]
  (accounts/put-address! tx user-uid (address person))
  (queries/put-person! tx {:user_uid             user-uid
                           :external_id          external-id
                           :user_name            user-name
                           :user_name_normalized (.toLowerCase ^String user-name Locale/ROOT)
                           :display_name         display-name
                           :formatted_name       formatted-name
                           :given_name           given-name
                           :family_name          family-name
                           :said_active          (if (get person :said-active? active?) 1 0)
                           :now                  (str (Instant/now))})
  (set-active! tx user-uid active?))


(defn- follow-name!
  "Changing a name also renames a page in Fluree. The rest does not wait for that: whoever
  has to go, goes. What cannot be done now is done when they sign in."
  [store {:keys [rename!]} user-uid]
  (let [{:user/keys [display-name] :as account} (accounts/active store user-uid)
        new-name (shown-name (one store user-uid))]
    (when (and account (not= display-name new-name))
      (try
        (rename! account new-name #(accounts/put-name! store user-uid new-name))
        (catch Exception ex
          ;; Not its message, which can hold the name.
          (log/warn "Someone keeps the old name for now." {:error (.getName (class ex))}))))))


(defn- tell!
  "What follows from a change that is saved."
  [store {:keys [welcome! signed-out!] :as tell} user-uid was-active?]
  (let [is-active? (some? (accounts/active store user-uid))]
    (follow-name! store tell user-uid)
    (cond
      (and is-active? (not was-active?)) (welcome! store user-uid)
      (and was-active? (not is-active?)) (signed-out! user-uid))
    (one store user-uid)))


(defn- new-account!
  [tx {:keys [first-graph?]} person]
  (let [account (accounts/add! tx {:email        (address person)
                                   :display-name (shown-name person)
                                   :role         :member
                                   :waits?       true})]
    (when first-graph?
      (graph-access/join! tx graph-access/first-graph account))
    (:user/uid account)))


(defn add!
  [store tell person]
  (let [[user-uid was-active?]
        (refusal/translated
          (jdbc/with-transaction [tx (:datasource store)]
                                 (when-not (accounts/any? tx)
                                   (refusal/fail! :invalid "Athens has no account yet. Make the first one with the setup token."))
                                 (let [known    (queries/person-of-address tx {:email_normalized (accounts/normalize-email (address person))})
                                       _        (when (provisioned? known)
                                                  (refusal/fail! :taken "Another person has this email address."))
                                       user-uid (or (:user-uid known) (new-account! tx tell person))]
                                   (save! tx user-uid person)
                                   [user-uid (active? known)])))]
    (tell! store tell user-uid was-active?)))


(defn- change!
  "`person-of` makes the person of the row that is there now. Returns nil when there is none."
  [store tell user-uid person-of]
  (when-some [was (refusal/translated
                    (jdbc/with-transaction [tx (:datasource store)]
                                           (when-some [row (row-of tx user-uid)]
                                             (save! tx user-uid (person-of row))
                                             row)))]
    (tell! store tell user-uid (active? was))))


(defn replace!
  [store tell {:keys [id] :as person}]
  (change! store tell id (constantly person)))


(defn remove!
  [store {:keys [signed-out!]} user-uid]
  (when (refusal/translated
          (jdbc/with-transaction [tx (:datasource store)]
                                 (when (row-of tx user-uid)
                                   (accounts/delete! tx user-uid)
                                   (api-tokens/revoke-all! tx user-uid)
                                   (queries/leave-all-groups! tx {:user_uid user-uid})
                                   (queries/delete-person! tx {:user_uid user-uid})
                                   true)))
    (signed-out! user-uid)
    true))


(defn name-of
  [store user-uid]
  (let [row (row-of store user-uid)]
    (when (provisioned? row)
      (shown-name row))))


(defn of-identity!
  [store {:keys [external-id email email-verified?] :as identity}]
  (let [row (or (when external-id
                  (queries/person-of-external-id (:datasource store) {:external_id external-id}))
                (when (and email-verified? email)
                  (queries/person-of-address (:datasource store) {:email_normalized (accounts/normalize-email email)})))]
    (when (and (provisioned? row) (active? row))
      (accounts/connect! store (:user-uid row) identity)
      (accounts/active store (:user-uid row)))))


;; For a directory that is read again and again

(defn- said-active?
  [row]
  (= 1 (:said-active row)))


(defn- in-directory
  "The person that a row becomes when the directory has them. Whom an administrator took away
  since the directory named them stays away."
  [person row]
  (assoc person
         :active?      (or (not (said-active? row)) (active? row))
         :said-active? true))


(defn- as-before?
  [person row]
  (let [said (juxt :external-id :user-name :email :display-name :formatted-name :given-name :family-name)]
    (and (said-active? row)
         (= (said person) (said row)))))


(defn- take-over!
  "Someone with an address that was here before keeps the account of it, unless the directory
  still has another person for that account."
  [store tell {:keys [external-id] :as person} by-external-id by-address present?]
  (let [at-address (get by-address (accounts/normalize-email (address person)))
        row        (or (get by-external-id external-id)
                       (when-not (present? (:external-id at-address))
                         at-address))]
    (cond
      (nil? row)                (add! store tell (assoc person :active? true))
      (as-before? person row)   nil
      :else                     (change! store tell (:user-uid row) (partial in-directory person)))))


(defn- leave!
  "Someone new can have their user name."
  [store tell {:keys [user-uid]}]
  (change! store tell user-uid #(assoc (->person %) :user-name user-uid :active? false)))


(defn follow!
  "Makes these the people that the directory has. Returns the refusals, each with an
  `:external-id` and `:why`. Those that are gone go first. Someone new with the address of
  one that is gone is the same person, and so stays signed in."
  [store tell people]
  (let [rows           (queries/people (:datasource store) {})
        by-external-id (into {} (comp (filter :external-id) (map (juxt :external-id identity))) rows)
        by-address     (into {} (map (juxt :email-normalized identity)) rows)
        present?       (into #{} (map :external-id) people)
        new-address?   (into #{}
                             (comp (remove (comp by-external-id :external-id)) (keep :email) (map accounts/normalize-email))
                             people)
        gone           (filter #(and (said-active? %)
                                     (not (present? (:external-id %)))
                                     (not (new-address? (:email-normalized %))))
                               rows)]
    (into (refusal/each gone :external-id #(leave! store tell %))
          (refusal/each people :external-id #(take-over! store tell % by-external-id by-address present?)))))


(defn uids
  "The uid of each account, by the id that the directory has for the person."
  [store]
  (into {}
        (comp (filter :external-id) (map (juxt :external-id :user-uid)))
        (queries/people (:datasource store) {})))
