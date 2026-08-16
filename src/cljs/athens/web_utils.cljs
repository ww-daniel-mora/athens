(ns athens.web-utils
  "Web-client utilities that survive the removal of the Electron desktop
  build: resolving/describing the self-hosted backend a session talks to."
  (:require
    [clojure.string :as str]))


;; Overridden at build time via shadow-cljs.edn's :closure-defines, sourced
;; from package.json's version (see scripts/deploy.sh). "dev" is what shows
;; for any build outside deploy.sh's own release path, not a stale semver.
(goog-define VERSION "dev")


(defn version
  []
  VERSION)


(defn resolve-http-url
  [url]
  (if (or (str/starts-with? url "http://")
          (str/starts-with? url "https://"))
    url
    (str/join ["http://" url])))


(defn resolve-ws-url
  [url]
  (cond
    (str/starts-with? url "http://")  (str "ws://"  (last (str/split url #"http://")) "/ws")
    (str/starts-with? url "https://") (str "wss://" (last (str/split url #"https://")) "/ws")
    :else                             (str "ws://"  url "/ws")))


(defn self-hosted-db
  "Returns a map representing a self-hosted db.
   Self-hosted dbs are uniquely identified by the url.

   No :password field - that used to be part of this shape, sent along in
   the WS :presence/hello handshake, but real access control has always
   actually been the HTTP session cookie (see
   athens.self-hosted.auth/active-session-user, checked independently by
   both the REST API and the WS upgrade) - the handshake password was
   never read by the backend's actual auth decision. Kept as a real field
   here for a while anyway, which read as a second, parallel auth
   mechanism and cost real debugging time before being traced back to
   nothing. Removed rather than left in place unused."
  [name url]
  {:type     :self-hosted
   :name     name
   :id       url
   :url      url
   :http-url (resolve-http-url url)
   :ws-url   (resolve-ws-url url)})


(defn remote-db?
  [db]
  (-> db :type (= :self-hosted)))
