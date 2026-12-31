(ns athens.self-hosted.setup
  "How this server is set up, for an admin to read. The configuration decides, so nothing
  here can be changed from inside Athens."
  (:require
    [athens.self-hosted.components.oidc    :as oidc]
    [athens.self-hosted.web.api-v1.answers :as answers]
    [clojure.string                        :as string])
  (:import
    (java.net
      URI
      URISyntaxException)))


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


(defn- model
  [{:keys [url model]}]
  (when-not (string/blank? url)
    {:model model :address (address url)}))


(defn describe
  "What the settings of the configuration say, as `v1-schema/instance` has it under
  `:setup`. Nil stands for what is off. It never holds a password, a key or a token.
  `email` is what `invitation-mailer/setup` gives."
  [settings email]
  (let [{:keys [language-model transcription embeddings oidc ldap assets fluree encryption in-memory?]} settings]
    {:language-model (some-> (model language-model)
                             (assoc :text-cleanup     (boolean (:text-cleanup? language-model))
                                    :page-suggestions (boolean (:page-suggestions? language-model))
                                    :ask              (some? (answers/service language-model))))
     :transcription  (model transcription)
     :embeddings     (model embeddings)
     :single-sign-on (when oidc
                       {:address (address (:issuer oidc))
                        :sign-up (boolean (:allow-sign-up? oidc))})
     :directory      (when-some [kind (oidc/directory {:config settings})]
                       {:kind kind :address (when (= :ldap kind) (address (:url ldap)))})
     :email          (some-> email (update :address address))
     :files          (let [s3 (when (= :s3 (:backend assets)) (:s3 assets))]
                       {:address (address (:endpoint s3)) :bucket (:bucket s3)})
     :notes          (when-not in-memory?
                       {:address (address (:url fluree)) :ledger (:ledger fluree)})
     :encrypted      (not (string/blank? (:key encryption)))}))
