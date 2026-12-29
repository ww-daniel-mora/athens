(ns athens.features.install.core
  "Athens as an app. An installed Athens has an icon and its own window.

  It needs its server, as it does in a browser. Without it, a page
  says so and opens Athens once the server answers. That page is in
  `resources/public/service-worker.js`."
  (:require
    [athens.lib.graph-address.core :as graph-address]
    [athens.lib.logging.core :as log]
    [reagent.core            :as r]))


;; The browser's offer to install, an event that can be answered once.
(defonce ^:private offer (r/atom nil))


(defn- take-offer!
  [event]
  ;; Without this the browser may show a bar of its own.
  (.preventDefault event)
  (reset! offer event))


(defn- register-worker!
  []
  ;; Browsers have it only on a page that came over HTTPS or from localhost.
  (when-let [workers (.-serviceWorker js/navigator)]
    (-> (.register workers (if (= "" (graph-address/current-root))
                             "service-worker.js"
                             ;; One worker for all graphs, that of the first.
                             "/service-worker.js"))
        (.catch #(log/warn "No page for when the server is away:" (.-message %))))))


(defn start!
  "Listens for the browser's offer to install Athens, and registers the page that
  shows when the server cannot be reached. The app calls it once, when it starts."
  []
  (.addEventListener js/window "beforeinstallprompt" take-offer!)
  (.addEventListener js/window "appinstalled" #(reset! offer nil))
  (register-worker!))


(defn offered?
  "Checks whether the browser offers to install Athens. Some browsers never do, and
  none does when Athens is installed. A view that calls this updates when the answer
  changes."
  []
  (some? @offer))


(defn install!
  "Asks the user, in the browser's own dialog, whether to install Athens. Call it
  inside a click handler. Changes nothing when the browser does not offer it. The
  offer is over after that, until the browser makes a new one."
  []
  (when-let [event @offer]
    (reset! offer nil)
    (.prompt event)))
