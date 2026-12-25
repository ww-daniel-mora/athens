(ns athens.self-hosted.web.api-v1.instance-features
  "The 6 feature flags promoted from per-browser localStorage to a real
  server-side table (docs/adr/0005-adjacent: a genuinely new resource,
  not a consolidation, but PATCH for the same partial-update reason).
  Read side isn't a route here at all - every logged-in user needs the
  current values to render UI correctly, so they ride on
  /api/v1/auth/session instead of a second fetch (see web/api_v1/auth.clj),
  matching the oidc-enabled?/smtp-enabled? precedent. Only the admin-only
  write needs its own route."
  (:require
    [athens.self-hosted.secure-store       :as secure-store]
    [athens.self-hosted.web.api-v1.problem :as problem]
    [athens.self-hosted.web.api-v1.schema  :as v1-schema])
  (:import
    (clojure.lang
      ExceptionInfo)))


(defn- update-handler
  [store]
  (fn [{:keys [actor parameters]}]
    (try
      {:status 200
       :body   (secure-store/update-instance-features! store (:user/uid actor) (:body parameters))}
      (catch ExceptionInfo ex
        (or (problem/from-secure-store-exception ex) (throw ex))))))


(defn routes
  [store]
  ["/admin/features"
   {:patch {:summary    "Updates any subset of the 6 instance-wide feature flags. Admin only."
            :parameters {:body v1-schema/instance-features-update-body}
            :responses  {200 {:body v1-schema/instance-features}
                         403 {:body v1-schema/problem-response}}
            :handler    (update-handler store)}}])
