(ns athens.self-hosted.web.session
  "What the check against cross-site requests needs of Ring sessions. The sessions
  themselves are kept by `athens.features.sign-in.core`."
  (:require
    [ring.middleware.anti-forgery.strategy :as strategy]))


(def header-only-csrf
  "The CSRF check asks only for a header (see web/csrf-safe-header). The stock
  strategy would also create a session for every anonymous request, to hold a
  token that nothing reads."
  (reify strategy/Strategy
    (valid-token? [_ _request _token] false)

    (get-token [_ _request] nil)

    (write-token [_ _request response _token] response)))
