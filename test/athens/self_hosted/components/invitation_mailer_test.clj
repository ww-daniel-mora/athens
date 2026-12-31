(ns athens.self-hosted.components.invitation-mailer-test
  (:require
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [clojure.test                                      :refer [deftest is testing]])
  (:import
    (jakarta.mail
      AuthenticationFailedException
      MessagingException)
    (jakarta.mail.internet
      InternetAddress)
    (java.net
      ConnectException)
    (org.eclipse.angus.mail.smtp
      SMTPAddressFailedException)))


(deftest smtp-configuration-is-explicit-and-validated
  (testing "email delivery is disabled when no SMTP setting is present"
    (is (= {:enabled? false :public-url nil}
           (mailer/config-from-env {}))))
  (testing "a partially configured SMTP environment fails startup"
    (is (thrown-with-msg?
          clojure.lang.ExceptionInfo
          #"ATHENS_SMTP_ADDRESS is required"
          (mailer/config-from-env {"ATHENS_SMTP_SENDER" "athens@example.com"}))))
  (testing "authenticated implicit TLS configuration is accepted"
    (let [config (mailer/config-from-env
                   {"ATHENS_PUBLIC_URL"       "https://athens.example.com/"
                    "ATHENS_SMTP_ADDRESS"     "submissions://smtp.example.com:465"
                    "ATHENS_SMTP_SENDER"      "Athens <athens@example.com>"
                    "ATHENS_SMTP_USERNAME"    "athens@example.com"
                    "ATHENS_SMTP_PASSWORD"    "test-only-secret"
                    "ATHENS_SMTP_MAX_ATTEMPTS" "4"})]
      (is (:enabled? config))
      (is (= "https://athens.example.com" (:public-url config)))
      (is (= {:scheme "submissions"
              :host "smtp.example.com"
              :port 465
              :implicit-tls? true}
             (:endpoint config)))
      (is (= 4 (:max-attempts config))))))


(def ^:private configured
  (mailer/config-from-env {"ATHENS_PUBLIC_URL"    "https://athens.example.com"
                           "ATHENS_SMTP_ADDRESS"  "smtp://mail.example.com:587"
                           "ATHENS_SMTP_SENDER"   "athens@example.com"
                           "ATHENS_SMTP_USERNAME" "athens"
                           "ATHENS_SMTP_PASSWORD" "configured"
                           "ATHENS_SMTP_STARTTLS" "true"}))


(deftest what-an-admin-changed
  (let [with-changes #(#'mailer/with-changes %1 {:email %2})]
    (testing "wins over the environment"
      (is (= (assoc configured :sender "other@example.com") (with-changes configured {:sender "other@example.com"}))))
    (testing "changes nothing when there is nothing"
      (is (= configured (with-changes configured {}))))
    (testing "sends no password of the environment to another server"
      (is (= [nil nil {:scheme "smtps" :host "other" :port 465 :implicit-tls? true}]
             ((juxt :username :password :endpoint) (with-changes configured {:address "smtps://other"})))))
    (testing "turns email on once there is a server, a sender and the address of Athens"
      (let [off (mailer/config-from-env {})
            all {:address "smtp://mail:587" :sender "a@example.com" :public-url "https://a.example.com"}]
        (doseq [missing (keys all)]
          (is (false? (:enabled? (with-changes off (dissoc all missing)))) missing))
        (is (= {:enabled? true :public-url "https://a.example.com" :sender "a@example.com" :username nil :password nil
                :require-tls? true :starttls? true :timeout-ms 5000 :max-attempts 3 :retry-initial-ms 250
                :endpoint {:scheme "smtp" :host "mail" :port 587 :implicit-tls? false}}
               (with-changes off all)))
        (testing "and logs in only with both a username and a password"
          (is (= [nil nil] ((juxt :username :password) (with-changes off (assoc all :username "a")))))
          (is (= ["a" "b"] ((juxt :username :password) (with-changes off (assoc all :username "a" :password "b"))))))))))


(deftest retry-classification-distinguishes-transient-from-permanent-failures
  (let [address   (InternetAddress. "invitee@example.com")
        transient (SMTPAddressFailedException. address "RCPT TO" 450 "try later")
        permanent (SMTPAddressFailedException. address "RCPT TO" 550 "rejected")
        auth      (AuthenticationFailedException. "bad credentials")
        network   (doto (MessagingException. "connection failed")
                    (.setNextException (ConnectException. "refused")))]
    (is (#'mailer/transient-transport-error? transient))
    (is (not (#'mailer/transient-transport-error? permanent)))
    (is (not (#'mailer/transient-transport-error? auth)))
    (is (#'mailer/transient-transport-error? network))
    (is (= :smtp-transient (#'mailer/transport-error-code transient)))
    (is (= :smtp-permanent (#'mailer/transport-error-code permanent)))
    (is (= :authentication (#'mailer/transport-error-code auth)))
    (is (= :network-transient (#'mailer/transport-error-code network)))))


(deftest retry-sequence-has-a-derived-upper-bound
  (is (= 16125
         (#'mailer/maximum-request-ms
          {:timeout-ms 5000 :max-attempts 3 :retry-initial-ms 250}))))


(deftest the-email-says-which-graph-it-is-for
  (let [message (#'mailer/make-message
                 {:sender "athens@example.com" :endpoint {:host "localhost" :port 25}}
                 {:invite/email "invitee@example.com" :invite/graph-name "Book club" :invite/expires-at "2026-01-08T00:00:00Z"}
                 "https://athens.example.com/#/invite/token"
                 "<invite-1@athens.local>")
        text    (.getContent message)]
    (is (.contains ^String text "invited to the graph \"Book club\" in Athens"))
    (is (.contains ^String text "https://athens.example.com/#/invite/token"))))
