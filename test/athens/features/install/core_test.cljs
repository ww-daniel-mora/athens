(ns athens.features.install.core-test
  "What installing Athens promises. This file plays the browser: it makes the offers
  and holds the workers."
  (:require
    [athens.features.install.core :as install]
    [cljs.test                    :refer-macros [deftest is testing use-fixtures]]
    [reagent.core                 :as r]))


(def ^:private registered (atom []))


;; The app starts once, so the listeners are added once here too.
(defonce ^:private started
  (delay
    (let [own (js/Object.getOwnPropertyDescriptor js/navigator "serviceWorker")]
      (js/Object.defineProperty js/navigator "serviceWorker"
                                #js {:configurable true
                                     :value        #js {:register (fn [url]
                                                                    (swap! registered conj url)
                                                                    (js/Promise.reject (js/Error. "refused")))}})
      (install/start!)
      (if own
        (js/Object.defineProperty js/navigator "serviceWorker" own)
        (js-delete js/navigator "serviceWorker")))))


(defn- browser-offers!
  "Returns the event. Its `.-asked` counts how often the user was asked."
  []
  (let [event (js/Event. "beforeinstallprompt" #js {:cancelable true})]
    (set! (.-asked event) 0)
    (set! (.-prompt event) #(set! (.-asked event) (inc (.-asked event))))
    (.dispatchEvent js/window event)
    event))


(defn- installed!
  []
  (.dispatchEvent js/window (js/Event. "appinstalled")))


(use-fixtures :each {:before #(do @started (installed!))
                     :after  installed!})


(deftest starting
  (testing "registers the page for when the server cannot be reached"
    (is (= ["/service-worker.js"] @registered))))


(deftest the-offer
  (testing "is not there before the browser makes one"
    (is (false? (install/offered?))))

  (testing "is there after that, in place of the browser's own bar"
    (let [event (browser-offers!)]
      (is (true? (install/offered?)))
      (is (true? (.-defaultPrevented event)))))

  (testing "is over when Athens is installed, also from the browser's menu"
    (installed!)
    (is (false? (install/offered?))))

  (testing "updates a view when it comes and when it goes"
    (let [seen  (atom [])
          track (r/track! #(swap! seen conj (install/offered?)))]
      (browser-offers!)
      (r/flush)
      (installed!)
      (r/flush)
      (r/dispose! track)
      (is (= [false true false] @seen)))))


(deftest installing
  (testing "changes nothing without an offer"
    (install/install!)
    (is (false? (install/offered?))))

  (testing "asks the user once, and the offer is over"
    (let [event (browser-offers!)]
      (is (zero? (.-asked event)))
      (install/install!)
      (is (= 1 (.-asked event)))
      (is (false? (install/offered?)))
      (install/install!)
      (is (= 1 (.-asked event)))))

  (testing "asks through the new offer when the browser makes another"
    (let [older (browser-offers!)
          newer (browser-offers!)]
      (install/install!)
      (is (= [0 1] [(.-asked older) (.-asked newer)])))))
