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

  A refusal is an ex-info with `{:refused kind}` as its data."
  (:require
    [athens.features.accounts.core             :as accounts]
    [athens.features.server-setup.impl.queries :as queries]
    [athens.lib.sqlite.core                    :as sqlite]
    [clojure.data.json                         :as json]
    [next.jdbc                                 :as jdbc]))


(def ^:private settings
  {:language-model [:address :model :key :text-cleanup :page-suggestions :ask]
   :transcription  [:address :model :key]
   :email          [:address :sender :public-url :username :password]})


(def ^:private for-one-address [:key :username :password])


(defn changes
  "Returns the setup with only what an admin changed. A service without a change is left
  out. It holds keys and passwords, so never send it to anyone."
  [store]
  (reduce (fn [setup {:keys [service setting value]}]
            (assoc-in setup [(keyword service) (keyword setting)] (json/read-str value)))
          {}
          (queries/setup-changes (sqlite/connectable store) {})))


(defn in-force
  "Returns the setup `configured` with `changes` over it. Where a change names another
  address, the key, username and password of `configured` are left out."
  [configured changes]
  (reduce-kv (fn [setup service changed]
               (let [before (get configured service)
                     moved? (not= (:address before) (:address changed (:address before)))]
                 (assoc setup service (merge (if moved? (apply dissoc before for-one-address) before) changed))))
             configured
             changes))


(defn change!
  "Changes the settings in `wanted`, a setup, and returns all changes as `changes` does.
  What `wanted` does not name stays as it is, except that a new address takes away an
  earlier change to the key, username and password. A name that is no setting is ignored.

  Nil takes a change back. So does the value that the setting has in `configured`, the setup
  from the configuration. The values are not checked.

  Only an admin can. Refuses with `:not-active` or `:admin-required`, as
  `accounts/require-admin!` does."
  [store actor-uid configured wanted]
  (jdbc/with-transaction [tx (:datasource store)]
                         (accounts/require-admin! tx actor-uid)
                         (let [before (in-force configured (changes tx))]
                           (doseq [[service names] settings
                                   :let [asked      (select-keys (get wanted service) names)
                                         address-of #(get-in % [service :address])
                                         ;; Nil is the address of the configuration.
                                         moved?     (and (contains? asked :address)
                                                         (not= (address-of before) (or (:address asked) (address-of configured))))
                                         forgotten  (when moved? (zipmap (filter (set for-one-address) names) (repeat nil)))]
                                   [setting value] (merge forgotten asked)
                                   :let [where {:service (name service) :setting (name setting)}]]
                             (if (or (nil? value)
                                     ;; One for an address stays: the configured one may not go there.
                                     (and (not (some #{setting} for-one-address))
                                          (= value (get-in configured [service setting]))))
                               (queries/delete-setup-change! tx where)
                               (queries/put-setup-change! tx (assoc where :value (json/write-str value)))))
                           (changes tx))))
