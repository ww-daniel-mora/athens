(ns athens.self-hosted.setup
  "How this server is set up: what the configuration says, with what an admin changed over
  it. An admin reads it here without its secrets."
  (:require
    [athens.features.server-setup.core               :as server-setup]
    [athens.lib.ai-service.core                      :as ai-service]
    [athens.lib.wire.core                            :as wire]
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.components.oidc              :as oidc]
    [clojure.set                                     :as set]
    [clojure.string                                  :as string])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.net
      URI
      URISyntaxException)))


(def ^:private configured-names
  "The names in the configuration of what an admin can change of an AI service."
  {:url :address :model :model :key :key :text-cleanup? :text-cleanup :page-suggestions? :page-suggestions :ask? :ask})


(def ^:private ai-services [:language-model :transcription])


(defn configured
  "The setup, as `server-setup` describes it, that the configuration gives. `settings` are
  those of the configuration, and `invitation-mailer` knows those of email. It holds secrets."
  [settings invitation-mailer]
  (-> (select-keys settings ai-services)
      (update-vals #(-> (select-keys % (keys configured-names))
                        (set/rename-keys configured-names)
                        (update :address (fn [url] (some-> url string/trim not-empty)))))
      (assoc :email (some-> invitation-mailer mailer/configured))))


(defn in-force
  "The settings of the configuration with what an admin changed in them. An AI service that
  has no address or no model yet has no `:url`, and only Athens with an MCP server has
  `:ask?`."
  [settings store]
  (let [changed (server-setup/in-force (configured settings nil) (server-setup/changes store))]
    (reduce (fn [settings service]
              (let [{:keys [address model] :as now} (get changed service)]
                (update settings service merge
                        (set/rename-keys now (set/map-invert configured-names))
                        ;; The key of the configuration may not be for the address of now.
                        {:url (when-not (string/blank? model) address) :key (:key now)})))
            (update-in settings [:language-model :mcp-url] #(some-> % string/trim not-empty))
            ai-services)))


(defn current-services
  "Returns a function that gives the AI service in force for `:language-model` or
  `:transcription`, or nil when there is none. With a job as well, such as `:ask?`, it is nil
  when the service is not to do that job. It makes a service again only after a change.

  Throws now for settings of the configuration that cannot be used."
  [settings store]
  (doseq [service ai-services]
    (ai-service/service (get settings service)))
  (let [made (atom {})]
    (fn current
      ([service]
       (current service nil))
      ([service job]
       (let [wanted (get (in-force settings store) service)]
         (when (or (nil? job) (get wanted job))
           (let [[made-of made-service] (get @made service)]
             (if (= wanted made-of)
               made-service
               (let [new-service (ai-service/service wanted)]
                 (swap! made assoc service [wanted new-service])
                 new-service)))))))))


(defn- usable!
  "Runs `check`, and makes a refusal of what it throws."
  [check]
  (try
    (check)
    (catch ExceptionInfo ex
      (throw (ex-info (str (ex-message ex) ".") {:refused :bad-setup} ex)))))


(defn check-provider!
  "Throws like `check!` when a value in `provider` cannot be used. One that it does not have
  is right."
  [{:keys [address model key]}]
  (usable! #(ai-service/service {:url (or address "http://localhost") :model (or model "any") :key key})))


(defn check!
  "Throws when a value in the setup `wanted` cannot be used, with a message for the admin and
  `{:refused :bad-setup}` as its data. Asks no service."
  [{:keys [language-model transcription email]}]
  (run! check-provider! [language-model transcription])
  (usable! #(mailer/check! email)))


(defn address
  "An address of the configuration without what can hold a secret: a user, a password, a
  query and a fragment. Nil for no address, and for a text that is none."
  [text]
  (when-some [text (some-> text string/trim not-empty)]
    (try
      (let [uri (URI. text)]
        (when-some [host (.getHost uri)]
          (str (.getScheme uri) "://" host
               (when-not (neg? (.getPort uri)) (str ":" (.getPort uri)))
               (string/replace (.getPath uri) #"/+$" ""))))
      (catch URISyntaxException _ nil))))


(defn describe
  "What the settings of the configuration and the `changes` of an admin say, as
  `v1-schema/setup` has it. It never holds a password, a key or a token. `email` is what
  `mailer/configured` gives."
  [settings email changes]
  (let [{:keys [embeddings oidc ldap assets fluree encryption in-memory?]} settings
        before  (assoc (configured settings nil) :email email)
        now     (server-setup/in-force before changes)
        ;; With the provider of the configuration in use everywhere.
        own     (server-setup/in-force before (update-vals changes #(dissoc % :provider)))
        changed #(sort (map name (keys (wire/public (dissoc (get changes %) :provider :providers)))))
        shown   (fn [{:keys [key model] :as provider}]
                  {:model (not-empty model) :address (address (:address provider)) :has-key (not (string/blank? key))})
        model   (fn [service]
                  (let [{:keys [provider providers]} (get changes service)]
                    (assoc (shown (get now service))
                           :changed   (changed service)
                           :provider  provider
                           :providers (into [(assoc (shown (get own service)) :id nil :name nil)]
                                            (map #(merge (shown %) (select-keys % [:id :name])))
                                            providers)
                           :choices   (mapv #(set/rename-keys (select-keys % [:name :url :model]) {:url :address})
                                            (get-in settings [service :providers])))))
        {:keys [text-cleanup page-suggestions ask]} (:language-model now)]
    {:language-model (assoc (model :language-model)
                            :text-cleanup     (boolean text-cleanup)
                            :page-suggestions (boolean page-suggestions)
                            :ask              (when-not (string/blank? (-> settings :language-model :mcp-url)) (boolean ask)))
     :transcription  (model :transcription)
     :embeddings     (when-not (string/blank? (:url embeddings))
                       {:model (:model embeddings) :address (address (:url embeddings))})
     :single-sign-on (when oidc
                       {:address (address (:issuer oidc))
                        :sign-up (boolean (:allow-sign-up? oidc))})
     :directory      (when-some [kind (oidc/directory {:config settings})]
                       {:kind kind :address (when (= :ldap kind) (address (:url ldap)))})
     :email          (let [{:keys [sender public-url username password] :as email} (:email now)]
                       {:address (address (:address email)) :sender sender :public-url public-url :username username
                        :has-password (some? password) :changed (changed :email)})
     :files          (let [s3 (when (= :s3 (:backend assets)) (:s3 assets))]
                       {:address (address (:endpoint s3)) :bucket (:bucket s3)})
     :notes          (when-not in-memory?
                       {:address (address (:url fluree)) :ledger (:ledger fluree)})
     :encrypted      (not (string/blank? (:key encryption)))}))
