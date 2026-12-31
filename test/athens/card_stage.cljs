(ns athens.card-stage
  "Draws a card as the app does, plays the server, and uses the card as a person does."
  (:require
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    [athens.features.session.core :as session]
    [athens.features.themes.core  :as themes]
    [athens.subs]
    [cljs.test                    :refer-macros [is]]
    [re-frame.core                :as rf]
    [re-frame.db                  :as rf-db]
    [reagent.dom.client           :as rdom]))


(def asked
  "The requests, in order."
  (atom []))


(def heard
  "The events of the rest of the app that were dispatched."
  (atom []))


(def ada
  {:user/uid "u-ada9" :user/display-name "Ada" :user/email "ada@athens.test"
   :user/role :admin :user/auth-method :password :user/status :active})


(defn signed-in
  "An app state with `user` signed in. `answer` is what else the server said."
  ([] (signed-in ada {}))
  ([user answer]
   (session/signed-in {:athens/persist {:settings {:color "#0071ed"}}}
                      (assoc answer :user user))))


(defn tick
  "Waits until what was dispatched is drawn. Reagent draws at the next frame, which can take
  longer than any time that is long enough on a computer with nothing else to do."
  []
  (js/Promise. (fn [ok]
                 (js/setTimeout
                   (fn []
                     (js/requestAnimationFrame #(js/setTimeout ok 10)))
                   60))))


(defn text
  [el]
  (.-textContent el))


(defn all
  [el selector]
  (vec (array-seq (.querySelectorAll el selector))))


(defn named
  "The elements of `selector` with this text."
  [el selector label]
  (filterv #(= label (.-textContent %)) (all el selector)))


(defn click!
  "Clicks button `n` with this text, the first one without `n`."
  ([el label] (click! el label 0))
  ([el label n]
   (let [button (nth (named el "button" label) n nil)]
     (is (some? button) (str "the button " label))
     (some-> button .click))
   (tick)))


(defn set!*
  "Sets the value of an input or a select as typing and choosing do."
  [input value]
  (is (some? input) (str "the field for " value))
  (when input
    (let [select? (= "SELECT" (.-tagName input))
          proto   (if select? js/HTMLSelectElement js/HTMLInputElement)
          setter  (.-set (js/Object.getOwnPropertyDescriptor (.-prototype proto) "value"))]
      (.call setter input value)
      (.dispatchEvent input (js/Event. (if select? "change" "input") #js {:bubbles true}))))
  (tick))


(defn request
  "Method, path and body of each request."
  []
  (mapv (juxt #(:method % :get) :path :body) @asked))


(defn answer!
  "Lets the server answer the newest request for `path` with success."
  [path body]
  (let [asked (last (filter #(= path (:path %)) @asked))]
    (is (some? asked) (str "a request for " path))
    (some-> (:on-success asked) (conj body) rf/dispatch))
  (tick))


(defn refuse!
  "Lets the server refuse the newest request for `path`."
  [path detail]
  (let [asked (last (filter #(= path (:path %)) @asked))]
    (is (some? asked) (str "a request for " path))
    (some-> (:on-failure asked) (conj {:status 400 :body (when detail {:detail detail})}) rf/dispatch))
  (tick))


(defn own?
  "Checks whether the app state keeps `message` under keys of `brick` only, so that no
  other part of the app can show it."
  [message brick]
  (let [holding (keep (fn [[k v]] (when (= message v) k)) @rf-db/app-db)]
    (and (seq holding)
         (every? #(some-> (namespace %) (.startsWith (str "athens.features." brick "."))) holding))))


(defn- with-theme!
  "Gives the document the colors of the theme. Returns a function that takes them away."
  []
  (let [style (.. js/document -documentElement -style)
        theme (js/Object.entries (themes/style (themes/chosen) false))]
    (doseq [[property value] theme]
      (.setProperty style property value))
    #(doseq [[property] theme]
       (.removeProperty style property))))


(defn drawn
  "Draws `component` in a new element, calls `f` with it and removes it. `f` returns a
  promise."
  [component f]
  (let [take-theme-away! (with-theme!)
        el               (js/document.createElement "div")
        _                (js/document.body.appendChild el)
        root             (rdom/create-root el)]
    (rdom/render root [:> ChakraProvider {:value theme} component])
    (-> (tick)
        (.then #(f el))
        (.finally (fn []
                    (rdom/unmount root)
                    (.remove el)
                    (take-theme-away!))))))


(defn stage
  "Runs `f`, which returns a promise, on the app state `db`, with the server and the
  events `others` of the rest of the app played here. Restores all after, then calls
  `done`."
  [db others done f]
  (let [restore (rf/make-restore-fn)]
    (reset! asked [])
    (reset! heard [])
    (reset! rf-db/app-db db)
    (rf/clear-subscription-cache!)
    (rf/reg-fx :api #(swap! asked conj %))
    (doseq [event others]
      (rf/reg-event-fx event (fn [_ v] (swap! heard conj v) nil)))
    (-> (f)
        (.catch #(is (nil? %) (str %)))
        (.finally (fn []
                    (restore)
                    (rf/clear-subscription-cache!)
                    (done))))))
