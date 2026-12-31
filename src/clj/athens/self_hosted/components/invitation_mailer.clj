(ns athens.self-hosted.components.invitation-mailer
  "Synchronous SMTP delivery for email-bound invitations.

  The configuration comes from the environment, so SMTP credentials never enter CONFIG_EDN.
  What an admin changed in Athens wins over it. Startup validates configuration shape but
  deliberately makes no network call."
  (:require
    [athens.features.server-setup.core     :as server-setup]
    [athens.lib.logging.core               :as log]
    [athens.self-hosted.components.metrics :as metrics]
    [clojure.java.io                       :as io]
    [clojure.string                        :as str]
    [com.stuartsierra.component            :as component])
  (:import
    (clojure.lang
      ExceptionInfo)
    (io.github.resilience4j.core
      IntervalFunction)
    (io.github.resilience4j.retry
      Retry
      RetryConfig)
    (jakarta.mail
      AuthenticationFailedException
      Message$RecipientType
      MessagingException
      Session)
    (jakarta.mail.internet
      InternetAddress
      MimeMessage)
    (java.net
      ConnectException
      SocketException
      SocketTimeoutException
      URI
      URLEncoder)
    (java.nio.charset
      StandardCharsets)
    (java.util
      Date
      Properties)
    (java.util.function
      Predicate)
    (org.eclipse.angus.mail.smtp
      SMTPAddressFailedException
      SMTPSendFailedException)
    (org.eclipse.angus.mail.util
      MailConnectException)))


(defprotocol InvitationMailer

  (enabled? [this])

  (configured
    [this]
    "What the environment says, as the `:email` of a setup in `athens.features.server-setup.core`.
    Without what an admin changed. It holds the password.")

  (invitation-url [this raw-token])

  (send-invitation-email! [this invite raw-token]))


(defn- config-error!
  [message data]
  (throw (ex-info message (assoc data :invitation-mailer/error :invalid-config))))


(defn- parse-bool
  [env key default]
  (if-let [value (get env key)]
    (case (str/lower-case value)
      "true" true
      "false" false
      (config-error! (str key " must be true or false") {:key key}))
    default))


(defn- parse-positive-long
  [env key default]
  (if-let [value (get env key)]
    (try
      (let [parsed (Long/parseLong value)]
        (when-not (pos? parsed)
          (config-error! (str key " must be positive") {:key key}))
        parsed)
      (catch NumberFormatException _
        (config-error! (str key " must be an integer") {:key key})))
    default))


(defn- read-secret-file
  [path]
  (try
    (str/replace (slurp (io/file path)) #"\r?\n$" "")
    (catch Exception ex
      (throw (ex-info "Could not read ATHENS_SMTP_PASSWORD_FILE"
                      {:invitation-mailer/error :invalid-config}
                      ex)))))


(defn- smtp-endpoint
  "Its errors name the variable of the environment. `check!` has those for an admin."
  [address]
  (try
    (let [uri      (URI. address)
          scheme   (some-> (.getScheme uri) str/lower-case)
          implicit? (contains? #{"smtps" "submissions"} scheme)
          host     (.getHost uri)
          port     (let [configured (.getPort uri)]
                     (if (neg? configured) (if implicit? 465 25) configured))]
      (when-not (#{"smtp" "smtps" "submissions"} scheme)
        (config-error! "ATHENS_SMTP_ADDRESS must use smtp://, smtps://, or submissions://"
                       {:key "ATHENS_SMTP_ADDRESS"}))
      (when (str/blank? host)
        (config-error! "ATHENS_SMTP_ADDRESS must include a host"
                       {:key "ATHENS_SMTP_ADDRESS"}))
      (when (or (.getUserInfo uri)
                (not (str/blank? (.getPath uri)))
                (.getQuery uri)
                (.getFragment uri))
        (config-error! "ATHENS_SMTP_ADDRESS must be an endpoint with no credentials, path, query, or fragment"
                       {:key "ATHENS_SMTP_ADDRESS"}))
      {:scheme scheme :host host :port port :implicit-tls? implicit?})
    (catch java.net.URISyntaxException ex
      (throw (ex-info "ATHENS_SMTP_ADDRESS is not a valid URI"
                      {:invitation-mailer/error :invalid-config}
                      ex)))))


(defn- public-origin
  [value]
  (try
    (let [uri (URI. value)]
      (when-not (and (= "https" (some-> (.getScheme uri) str/lower-case))
                     (.getHost uri)
                     (or (str/blank? (.getPath uri)) (= "/" (.getPath uri)))
                     (nil? (.getQuery uri))
                     (nil? (.getFragment uri)))
        (config-error! "ATHENS_PUBLIC_URL must be an HTTPS origin with no path, query, or fragment"
                       {:key "ATHENS_PUBLIC_URL"}))
      (str/replace value #"/$" ""))
    (catch java.net.URISyntaxException ex
      (throw (ex-info "ATHENS_PUBLIC_URL is not a valid URI"
                      {:invitation-mailer/error :invalid-config}
                      ex)))))


(defn- validate-sender
  [sender]
  (try
    (doto (InternetAddress. sender) (.validate))
    sender
    (catch Exception ex
      (throw (ex-info "ATHENS_SMTP_SENDER is not a valid mailbox"
                      {:invitation-mailer/error :invalid-config}
                      ex)))))


(defn config-from-env
  ([] (config-from-env (System/getenv)))
  ([env]
   (let [address       (get env "ATHENS_SMTP_ADDRESS")
         smtp-vars     (select-keys env ["ATHENS_SMTP_USERNAME"
                                         "ATHENS_SMTP_PASSWORD"
                                         "ATHENS_SMTP_PASSWORD_FILE"
                                         "ATHENS_SMTP_SENDER"
                                         "ATHENS_SMTP_REQUIRE_TLS"
                                         "ATHENS_SMTP_STARTTLS"
                                         "ATHENS_SMTP_TIMEOUT_MS"
                                         "ATHENS_SMTP_MAX_ATTEMPTS"
                                         "ATHENS_SMTP_RETRY_INITIAL_MS"])
         direct-pass   (get env "ATHENS_SMTP_PASSWORD")
         password-file (get env "ATHENS_SMTP_PASSWORD_FILE")]
     (cond
       (and (nil? address) (seq smtp-vars))
       (config-error! "ATHENS_SMTP_ADDRESS is required when any ATHENS_SMTP_* variable is set"
                      {:key "ATHENS_SMTP_ADDRESS"})

       (nil? address)
       {:enabled?   false
        :public-url (some-> (get env "ATHENS_PUBLIC_URL") public-origin)}

       :else
       (let [public-url  (get env "ATHENS_PUBLIC_URL")
             sender      (get env "ATHENS_SMTP_SENDER")
             username    (get env "ATHENS_SMTP_USERNAME")
             require-tls (parse-bool env "ATHENS_SMTP_REQUIRE_TLS" true)
             starttls    (parse-bool env "ATHENS_SMTP_STARTTLS" true)
             endpoint    (smtp-endpoint address)]
         (when (or (str/blank? public-url) (str/blank? sender))
           (config-error! "ATHENS_PUBLIC_URL and ATHENS_SMTP_SENDER are required when SMTP is enabled"
                          {}))
         (when (and direct-pass password-file)
           (config-error! "ATHENS_SMTP_PASSWORD and ATHENS_SMTP_PASSWORD_FILE are mutually exclusive"
                          {}))
         (when (not= (boolean username) (boolean (or direct-pass password-file)))
           (config-error! "SMTP username and password must either both be set or both be absent" {}))
         (when (and require-tls (not (:implicit-tls? endpoint)) (not starttls))
           (config-error! "TLS is required but both implicit TLS and STARTTLS are disabled" {}))
         {:enabled?         true
          :public-url       (public-origin public-url)
          :sender           (validate-sender sender)
          :username         username
          :password         (or direct-pass (some-> password-file read-secret-file))
          :require-tls?     require-tls
          :starttls?        starttls
          :timeout-ms       (parse-positive-long env "ATHENS_SMTP_TIMEOUT_MS" 5000)
          :max-attempts     (parse-positive-long env "ATHENS_SMTP_MAX_ATTEMPTS" 3)
          :retry-initial-ms (parse-positive-long env "ATHENS_SMTP_RETRY_INITIAL_MS" 250)
          :endpoint         endpoint})))))


(def ^:private endpoint-text
  "The address of an endpoint, as `smtp-endpoint` reads it."
  #(str (:scheme %) "://" (:host %) ":" (:port %)))


(defn- configured-email
  [{:keys [endpoint sender public-url username password]}]
  {:address (some-> endpoint endpoint-text) :sender sender :public-url public-url :username username :password password})


(def ^:private defaults
  "What the environment says about the rest when it says nothing about email."
  {:require-tls? true :starttls? true :timeout-ms 5000 :max-attempts 3 :retry-initial-ms 250})


(defn- with-changes
  "`smtp-config` with what an admin changed. Email is on when all is there that it needs."
  [smtp-config changes]
  (let [{:keys [address sender public-url username password]}
        (:email (server-setup/in-force {:email (configured-email smtp-config)} changes))
        account? (and username password)]
    (merge defaults
           smtp-config
           {:enabled?   (every? some? [address sender public-url])
            :endpoint   (some-> address smtp-endpoint)
            :sender     sender
            :public-url public-url
            :username   (when account? username)
            :password   (when account? password)})))


(defn check!
  "Throws when a value of `email`, the `:email` of a setup, cannot be used. The message is for
  the admin who typed it."
  [{:keys [address sender public-url]}]
  (doseq [[value read-value message] [[address smtp-endpoint "The address of a mail server has to be like smtp://host:587 or smtps://host:465"]
                                      [sender validate-sender "The sender has to be an email address"]
                                      [public-url public-origin "The address of Athens has to be like https://athens.example.com"]]]
    (when value
      (try
        (read-value value)
        (catch ExceptionInfo ex
          (throw (ex-info message (ex-data ex) ex)))))))


(defn- transport-exception-chain
  [^Throwable ex]
  (take-while some?
              (iterate (fn [^Throwable current]
                         (cond
                           (instance? MessagingException current)
                           (or (.getNextException ^MessagingException current)
                               (.getCause current))
                           :else (.getCause current)))
                       ex)))


(defn- smtp-return-code
  [^Throwable ex]
  (some (fn [cause]
          (cond
            (instance? SMTPSendFailedException cause)
            (.getReturnCode ^SMTPSendFailedException cause)
            (instance? SMTPAddressFailedException cause)
            (.getReturnCode ^SMTPAddressFailedException cause)))
        (transport-exception-chain ex)))


(defn- transient-transport-error?
  [^Throwable ex]
  (let [causes (transport-exception-chain ex)
        code   (smtp-return-code ex)]
    (and (not-any? #(instance? AuthenticationFailedException %) causes)
         (or (some #(or (instance? MailConnectException %)
                        (instance? SocketTimeoutException %)
                        (instance? ConnectException %)
                        (instance? SocketException %))
                   causes)
             (and code (<= 400 code 499))))))


(defn- mail-transport-exception?
  [^Throwable ex]
  (some #(instance? MessagingException %) (transport-exception-chain ex)))


(defn- transport-error-code
  [^Throwable ex]
  (let [code (smtp-return-code ex)]
    (cond
      (some #(instance? AuthenticationFailedException %)
            (transport-exception-chain ex)) :authentication
      (and code (<= 400 code 499)) :smtp-transient
      code :smtp-permanent
      (transient-transport-error? ex) :network-transient
      :else :transport-permanent)))


(defn- mail-properties
  [{:keys [endpoint timeout-ms starttls? require-tls? username]}]
  (let [{:keys [host port implicit-tls?]} endpoint
        protocol (if implicit-tls? "smtps" "smtp")
        prefix   (str "mail." protocol ".")]
    (doto (Properties.)
      (.setProperty "mail.transport.protocol" protocol)
      (.setProperty (str prefix "host") host)
      (.setProperty (str prefix "port") (str port))
      (.setProperty (str prefix "auth") (str (boolean username)))
      (.setProperty (str prefix "connectiontimeout") (str timeout-ms))
      (.setProperty (str prefix "timeout") (str timeout-ms))
      (.setProperty (str prefix "writetimeout") (str timeout-ms))
      (.setProperty (str prefix "ssl.checkserveridentity") "true")
      (.setProperty (str prefix "ssl.enable") (str implicit-tls?))
      (.setProperty (str prefix "starttls.enable") (str (and (not implicit-tls?) starttls?)))
      (.setProperty (str prefix "starttls.required") (str (and (not implicit-tls?) require-tls?))))))


(defn- make-message
  [smtp-config invite url message-id]
  (let [session (Session/getInstance (mail-properties smtp-config))
        message (MimeMessage. session)]
    (.setFrom message (InternetAddress. (:sender smtp-config)))
    (.setRecipient message Message$RecipientType/TO (InternetAddress. (:invite/email invite)))
    (.setSubject message "Your Athens invitation" (.name StandardCharsets/UTF_8))
    (.setSentDate message (Date.))
    (.setText message
              (str "You have been invited to the graph \"" (:invite/graph-name invite) "\" in Athens.\n\n"
                   "This invitation can be used once and expires at "
                   (:invite/expires-at invite) ".\n\n" url "\n")
              (.name StandardCharsets/UTF_8))
    (.saveChanges message)
    (.setHeader message "Message-ID" message-id)
    message))


(defn- send-once!
  [smtp-config invite url message-id]
  (let [message   (make-message smtp-config invite url message-id)
        session   (.getSession message)
        transport (.getTransport session)]
    (try
      (let [{:keys [host port]} (:endpoint smtp-config)]
        (.connect transport host (int port) (:username smtp-config) (:password smtp-config))
        (.sendMessage transport message (.getAllRecipients message)))
      (finally
        (when (.isConnected transport)
          (.close transport))))))


(defn- retry-instance
  [{:keys [max-attempts retry-initial-ms]} deadline-nanos]
  (let [interval (IntervalFunction/ofExponentialRandomBackoff
                   (long retry-initial-ms) 2.0 0.5)
        config   (-> (RetryConfig/custom)
                     (.maxAttempts (int max-attempts))
                     (.intervalFunction interval)
                     (.retryOnException
                       (reify Predicate
                         (test
                           [_ ex]
                           (and (< (System/nanoTime) deadline-nanos)
                                (transient-transport-error? ex)))))
                     (.build))]
    (Retry/of "invitation-smtp" config)))


(defn- maximum-request-ms
  "A deterministic request deadline derived from the per-attempt I/O timeout,
  attempt cap, and maximum jittered exponential backoff. This avoids a second
  timeout knob while bounding the complete synchronous retry sequence."
  [{:keys [timeout-ms max-attempts retry-initial-ms]}]
  (let [attempts (long max-attempts)
        ;; IntervalFunction jitter factor is 0.5, so 1.5 is its upper bound.
        max-backoff-ms
        (reduce + 0
                (map (fn [retry-index]
                       (long (Math/ceil
                               (* 1.5 retry-initial-ms
                                  (Math/pow 2.0 retry-index)))))
                     (range (max 0 (dec attempts)))))]
    (+ (* attempts (long timeout-ms)) max-backoff-ms)))


(defn- in-force
  [{:keys [smtp-config secure-store]}]
  (cond-> smtp-config
    secure-store (with-changes (server-setup/changes secure-store))))


(defrecord SmtpInvitationMailer
  [smtp-config secure-store]

  component/Lifecycle

  (start
    [component]
    (let [smtp-config (config-from-env)]
      (log/info (if (:enabled? smtp-config)
                  "SMTP invitation delivery configured"
                  "SMTP invitation delivery disabled"))
      (assoc component :smtp-config smtp-config)))


  (stop
    [component]
    (assoc component :smtp-config nil))


  InvitationMailer

  (enabled? [this] (boolean (:enabled? (in-force this))))


  (configured [_] (configured-email smtp-config))


  (invitation-url
    [this raw-token]
    (str (or (:public-url (in-force this)) "")
         "/#/invite/"
         (URLEncoder/encode raw-token StandardCharsets/UTF_8)))


  (send-invitation-email!
    [this invite raw-token]
    (when-not (enabled? this)
      (throw (ex-info "Email invitations are unavailable because SMTP is not configured"
                      {:invitation-mailer/error :not-configured})))
    (let [smtp-config (in-force this)
          url        (invitation-url this raw-token)
          message-id (str "<invite-" (:invite/uid invite) "@athens.local>")
          attempts   (atom 0)
          deadline   (+ (System/nanoTime)
                        (* 1000000 (maximum-request-ms smtp-config)))
          retry      (retry-instance smtp-config deadline)
          callable   (reify java.util.concurrent.Callable
                       (call
                         [_]
                         (let [attempt (swap! attempts inc)]
                           (when (> attempt 1)
                             (metrics/inc! :athens/invitation-email-retries-total))
                           (send-once! smtp-config invite url message-id)
                           true)))]
      (try
        (.call (Retry/decorateCallable retry callable))
        (metrics/inc! :athens/invitation-email-deliveries-total
                      {:status "sent" :error "none"})
        {:attempts @attempts}
        (catch Exception ex
          (if (mail-transport-exception? ex)
            (let [error-code (transport-error-code ex)]
              (metrics/inc! :athens/invitation-email-deliveries-total
                            {:status "failed" :error (name error-code)})
              (throw (ex-info "Invitation email delivery failed"
                              {:invitation-mailer/error :delivery-failed
                               :error-code error-code
                               :attempts @attempts}
                              ex)))
            ;; Do not turn application defects into expected delivery errors.
            (throw ex)))))))


(defn new-invitation-mailer
  []
  (map->SmtpInvitationMailer {}))
