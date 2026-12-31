(ns athens.features.server-setup.core
  "What an admin changed in how the server is set up. A change wins over the configuration
  that the server started with, until someone takes it back.

  A setup is a map from services to their settings:

  - `:language-model` has `:address`, `:model`, `:key`, `:text-cleanup`, `:page-suggestions`
    and `:ask`.
  - `:transcription` has `:address`, `:model` and `:key`.
  - `:email` has `:address`, `:sender`, `:public-url`, `:username` and `:password`.

  A `:key`, a `:username` and a `:password` are for the service at one address. They never
  go to another one.

  A language model and a transcription can have more providers than the one of the
  configuration: each is a map with an `:id`, a `:name`, an `:address`, a `:model` and a
  `:key`, which is nil for one that needs none. One provider at a time is in use.

  A refusal is an ex-info with `{:refused kind}` as its data."
  (:require
    [athens.features.accounts.core             :as accounts]
    [athens.features.server-setup.impl.queries :as queries]
    [athens.lib.sqlite.core                    :as sqlite]
    [clojure.data.json                         :as json]
    [next.jdbc                                 :as jdbc]))


(def ^:private settings
  {:language-model [:address :model :key :text-cleanup :page-suggestions :ask :provider]
   :transcription  [:address :model :key :provider]
   :email          [:address :sender :public-url :username :password]})


(def ^:private for-one-address [:key :username :password])


(defn changes
  "Returns the setup with only what an admin changed. A service without a change is left
  out. One that has more providers has them at `:providers`, in the order in which they were
  added, and the id of the one in use at `:provider`, unless that is the one of the
  configuration. It holds keys and passwords, so never send it to anyone."
  [store]
  (let [connectable (sqlite/connectable store)
        changed     (reduce (fn [setup {:keys [service setting value]}]
                              (assoc-in setup [(keyword service) (keyword setting)] (json/read-str value)))
                            {}
                            (queries/setup-changes connectable {}))]
    (reduce (fn [setup {:keys [service] :as provider}]
              (update-in setup [(keyword service) :providers] (fnil conj []) (dissoc provider :service)))
            changed
            (queries/providers connectable {}))))


(defn- changed-over
  "The settings `before` of a service with what an admin changed in them."
  [before changed]
  (let [moved? (not= (:address before) (:address changed (:address before)))]
    (merge (if moved? (apply dissoc before for-one-address) before)
           (dissoc changed :provider :providers))))


(defn in-force
  "Returns the setup `configured` with `changes` over it. Where a change names another
  address, the key, username and password of `configured` are left out. A service with
  another provider in use has the address, the model and the key of that one."
  [configured changes]
  (reduce-kv (fn [setup service {:keys [provider providers] :as changed}]
               (assoc setup service
                      (merge (changed-over (get configured service) changed)
                             (some #(when (= provider (:id %)) (select-keys % [:address :model :key])) providers))))
             configured
             changes))


(defn- refuse
  [kind message]
  (throw (ex-info message {:refused kind})))


(defn- provider!
  "The provider with this id, or a refusal."
  [tx id]
  (or (queries/provider tx {:id id})
      (refuse :not-found "There is no such provider.")))


(defn- put-change!
  [tx service setting value]
  (queries/put-setup-change! tx {:service (name service) :setting (name setting) :value (json/write-str value)}))


(defn- delete-change!
  [tx service setting]
  (queries/delete-setup-change! tx {:service (name service) :setting (name setting)}))


(defn change!
  "Changes the settings in `wanted`, a setup, and returns all changes as `changes` does.
  What `wanted` does not name stays as it is, except that a new address takes away an
  earlier change to the key, username and password. A name that is no setting is ignored.

  Nil takes a change back. So does the value that the setting has in `configured`, the setup
  from the configuration. The values are not checked. `:provider` is the id of the provider
  to use from now on, or nil for the one of the configuration. The address, the model and
  the key are always those of the latter.

  Only an admin can. Refuses with `:not-active` or `:admin-required`, as
  `accounts/require-admin!` does, and with `:not-found` for a provider that the service does
  not have."
  [store actor-uid configured wanted]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx actor-uid)
                         (let [before (changes tx)]
                           (doseq [[service names] settings
                                   :let [asked      (select-keys (get wanted service) names)
                                         configured (get configured service)
                                         address    (:address (changed-over configured (get before service)))
                                         ;; Nil is the address of the configuration.
                                         moved?     (and (contains? asked :address)
                                                         (not= address (or (:address asked) (:address configured))))
                                         forgotten  (when moved? (zipmap (filter (set for-one-address) names) (repeat nil)))]
                                   [setting value] (merge forgotten asked)]
                             (when (and (= :provider setting) (some? value)
                                        (not= (name service) (:service (provider! tx value))))
                               (refuse :not-found "There is no such provider."))
                             (if (or (nil? value)
                                     ;; One for an address stays: the configured one may not go there.
                                     (and (not (some #{setting} for-one-address))
                                          (= value (get configured setting))))
                               (delete-change! tx service setting)
                               (put-change! tx service setting value))))
                         (changes tx)))


(defn add-provider!
  "Adds `provider`, a map without an `:id`, to `service`, uses it from now on, and returns
  all changes as `changes` does. The values are not checked.

  Only an admin can, as with `change!`."
  [store actor-uid service provider]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx actor-uid)
                         (let [id (str (random-uuid))]
                           (queries/insert-provider! tx (-> (merge {:key nil} provider)
                                                            (select-keys [:name :address :model :key])
                                                            (assoc :id id :service (name service))))
                           (put-change! tx service :provider id))
                         (changes tx)))


(defn change-provider!
  "Changes the `:address`, the `:model` and the `:key` of the provider with this id to those
  in `wanted`, and returns all changes as `changes` does. What `wanted` does not name stays as
  it is, except that a new address takes the key away. The values are not checked.

  Only an admin can, as with `change!`. Refuses with `:not-found` when there is no such
  provider."
  [store actor-uid id wanted]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx actor-uid)
                         (let [before (provider! tx id)]
                           (queries/update-provider! tx (merge {:key nil} (changed-over before (select-keys wanted [:address :model :key])))))
                         (changes tx)))


(defn remove-provider!
  "Removes the provider with this id, with its key, and returns all changes as `changes`
  does. When it was in use, the one of the configuration is from now on.

  Only an admin can, as with `change!`. Refuses with `:not-found` when there is no such
  provider."
  [store actor-uid id]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx actor-uid)
                         (let [{:keys [service]} (provider! tx id)]
                           (queries/delete-provider! tx {:id id})
                           (when (= id (get-in (changes tx) [(keyword service) :provider]))
                             (delete-change! tx service :provider)))
                         (changes tx)))
