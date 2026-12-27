(ns athens.self-hosted.web.session
  "Ring sessions kept in the SecureStore, so that they expire and survive a
  restart."
  (:require
    [athens.self-hosted.secure-store          :as secure-store]
    [ring.middleware.anti-forgery.strategy    :as strategy]
    [ring.middleware.session                  :as ring.session]
    [ring.middleware.session.store            :as session.store]))


(defrecord SecureSessionStore
  [store]

  session.store/SessionStore

  (read-session [_ token] (secure-store/read-session store token))


  (write-session
    [_ token data]
    (if (and token (secure-store/update-session! store token data))
      token
      (secure-store/create-session! store data)))


  (delete-session
    [_ token]
    (secure-store/delete-session! store token)
    nil))


(def header-only-csrf
  "The CSRF check asks only for a header (see web/csrf-safe-header). The stock
  strategy would also create a session for every anonymous request, to hold a
  token that nothing reads."
  (reify strategy/Strategy
    (valid-token? [_ _request _token] false)

    (get-token [_ _request] nil)

    (write-token [_ _request response _token] response)))


(defn https?
  "Whether the browser used HTTPS. Behind a proxy only this header tells, and each proxy
  can add to it: the first one is what the browser used. A forged one can do no more
  than keep the forger's own cookie off plain HTTP."
  [{:keys [scheme headers]}]
  (or (= :https scheme)
      (some? (some->> (get headers "x-forwarded-proto") (re-find #"(?i)^\s*https\s*(?:,|$)")))))


(defn wrap-session
  [handler store]
  (let [wrap   (fn [secure?]
                 (ring.session/wrap-session
                   handler
                   {:store        (->SecureSessionStore store)
                    ;; Lax, not Strict: the return from single sign-on is a
                    ;; navigation from another site and needs the cookie.
                    :cookie-attrs {:http-only true
                                   :same-site :lax
                                   :secure    secure?
                                   :max-age   (.toSeconds ^java.time.Duration secure-store/session-lifetime)}}))
        plain  (wrap false)
        secure (wrap true)]
    (fn [request]
      (if (https? request)
        (secure request)
        (plain request)))))
