(ns athens.self-hosted.web.api-v1.users
  "The authenticated, non-sensitive account directory (uid/display-name
  only - no email/status/auth-method, deliberately narrower than the
  admin listing) and own-profile update under /api/v1 - session or PAT
  Bearer, either way (docs/adr/0003). No extra check here: wrap-actor
  already guarantees an active account before a request ever reaches
  this namespace, and secure-store/list-directory and update-profile!
  each re-verify that live against the actor-uid inside their own
  transaction anyway - matches web/users.clj's exact capability."
  (:require
    [athens.self-hosted.secure-store       :as secure-store]
    [athens.self-hosted.web.api-v1.problem :as problem]
    [athens.self-hosted.web.api-v1.schema  :as v1-schema])
  (:import
    (clojure.lang ExceptionInfo)))


(defn- list-directory-handler
  [store]
  (fn [{:keys [actor]}]
    {:status 200
     :body   {:users (secure-store/list-directory store (:user/uid actor))}}))


(defn- update-profile-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      (let [account (secure-store/update-profile! store (:user/uid actor) (:body parameters))]
        {:status 200
         :body   {:user/uid          (:user/uid account)
                  :user/display-name (:user/display-name account)
                  :user/role         (:user/role account)}})
      (catch ExceptionInfo ex
        (or (problem/from-secure-store-exception ex) (throw ex))))))


(defn routes
  [store]
  ["/users"
   ["" {:get {:summary   "The account directory (uid/display-name only) - every active user, not admin-only."
              :responses {200 {:body [:map [:users [:vector v1-schema/directory-entry]]]}}
              :handler   (list-directory-handler store)}}]

   ["/profile"
    {:post {:summary    "Updates the caller's own display name."
            :parameters {:body v1-schema/profile-update-body}
            :responses  {200 {:body v1-schema/session-account}
                         400 {:body v1-schema/problem-response}}
            :handler    (update-profile-handler store)}}]])
