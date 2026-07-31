(ns athens.web-utils
  "Web-client utilities that survive the removal of the Electron desktop
  build: resolving/describing the self-hosted backend a session talks to."
  (:require
    [clojure.string :as str]))


(goog-define VERSION "2.1.0-beta.5")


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
   Self-hosted dbs are uniquely identified by the url."
  [name url password]
  {:type     :self-hosted
   :name     name
   :id       url
   :url      url
   :password password
   :http-url (resolve-http-url url)
   :ws-url   (resolve-ws-url url)})


(defn remote-db?
  [db]
  (-> db :type (= :self-hosted)))
