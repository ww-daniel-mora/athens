(ns athens.self-hosted.web.admin-test
  (:require
    [athens.self-hosted.components.invitation-mailer :as mailer]
    [athens.self-hosted.secure-store                  :as secure-store]
    [athens.self-hosted.secure-store-test-helpers     :as helpers]
    [athens.self-hosted.web.admin                     :as admin]
    [clojure.string                                   :as str]
    [clojure.test                                     :refer [deftest is testing]]))


(defn- request!
  [store invitation-mailer admin-user path body]
  ((admin/make-routes store invitation-mailer)
   {:request-method :post
    :uri            path
    :session        {:user/uid (:user/uid admin-user)}
    :body-params    body}))


(defn- fake-mailer
  [send-fn]
  (reify mailer/InvitationMailer
    (enabled? [_] true)
    (invitation-url [_ raw-token]
      (str "https://athens.example.com/#/invite/" raw-token))
    (send-invitation-email! [_ invite raw-token]
      (send-fn invite raw-token))))


(deftest link-and-email-invitations-have-distinct-secret-surfaces
  (helpers/with-store
    (fn [store]
      (let [admin-user (helpers/bootstrap-admin! store)
            delivered  (atom nil)
            mailer      (fake-mailer
                          (fn [invite raw-token]
                            (reset! delivered {:invite invite :raw-token raw-token})
                            {:attempts 1}))]
        (testing "link creation returns its raw URL exactly on creation"
          (let [response (request! store mailer admin-user "/api/admin/invites/link"
                                   {:role :member})]
            (is (= 201 (:status response)))
            (is (str/includes? (get-in response [:body :url]) "athens_inv_"))))
        (testing "email creation sends the token but never returns it or its URL"
          (let [response (request! store mailer admin-user "/api/admin/invites/email"
                                   {:email "invitee@example.com" :role :member})
                rendered (pr-str response)]
            (is (= 201 (:status response)))
            (is (str/starts-with? (:raw-token @delivered) "athens_inv_"))
            (is (not (str/includes? rendered (:raw-token @delivered))))
            (is (not (contains? (:body response) :url)))
            (is (= :sent (get-in response [:body :invite :invite/email-delivery-status])))))))))


(deftest expected-delivery-failure-revokes-without-revealing-the-secret
  (helpers/with-store
    (fn [store]
      (let [admin-user (helpers/bootstrap-admin! store)
            raw-token  (atom nil)
            mailer     (fake-mailer
                         (fn [_invite token]
                           (reset! raw-token token)
                           (throw (ex-info "transport details"
                                           {:invitation-mailer/error :delivery-failed
                                            :attempts 3
                                            :error-code :network-transient}))))
            response   (request! store mailer admin-user "/api/admin/invites/email"
                                 {:email "failed@example.com" :role :member})
            invites    (secure-store/list-invites store (:user/uid admin-user))
            failed     (some #(when (= "failed@example.com" (:invite/email %)) %) invites)]
        (is (= 503 (:status response)))
        (is (not (str/includes? (pr-str response) @raw-token)))
        (is (= :failed (:invite/email-delivery-status failed)))
        (is (some? (:invite/revoked-at failed)))))))


(deftest programming-defects-escape-and-leave-a-visible-pending-invite
  (helpers/with-store
    (fn [store]
      (let [admin-user (helpers/bootstrap-admin! store)
            mailer     (fake-mailer (fn [& _] (throw (IllegalStateException. "bug"))))]
        (is (thrown-with-msg?
              IllegalStateException #"bug"
              (request! store mailer admin-user "/api/admin/invites/email"
                        {:email "pending@example.com" :role :member})))
        (let [pending (some #(when (= "pending@example.com" (:invite/email %)) %)
                            (secure-store/list-invites store (:user/uid admin-user)))]
          (is (= :pending (:invite/email-delivery-status pending)))
          (is (nil? (:invite/revoked-at pending))))))))
