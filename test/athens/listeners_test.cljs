(ns athens.listeners-test
  "What the keys and Cut do with selected blocks."
  (:require
    [athens.features.outline.core :as outline]
    [athens.listeners             :as listeners]
    [cljs.test                    :refer-macros [deftest is testing]]
    [goog.events.KeyCodes]
    [re-frame.core                :as rf]
    [re-frame.db                  :as rf-db])
  (:import
    (goog.events
      KeyCodes)))


(defn- calls
  "What the outline is asked to do when `f` runs with two selected blocks."
  [f]
  (let [calls (atom [])
        saved @rf-db/app-db]
    (reset! rf-db/app-db {:selection {:items ["a0000001b" "b0000002d"]}})
    (try
      (with-redefs [outline/delete-selected! #(swap! calls conj :delete)
                    outline/clear-selection! #(swap! calls conj :clear)
                    outline/indent!          #(swap! calls conj [:indent %])
                    outline/unindent!        #(swap! calls conj [:unindent %])]
        (f))
      @calls
      (finally
        (reset! rf-db/app-db saved)))))


(defn- press
  [key-code shift?]
  (calls #(listeners/multi-block-selection
            #js {:keyCode key-code :shiftKey shift? :preventDefault (fn [])})))


(deftest the-keys-of-a-selection
  (testing "Backspace and Delete delete it and select nothing"
    (is (= [:delete :clear] (press KeyCodes.BACKSPACE false)))
    (is (= [:delete :clear] (press KeyCodes.DELETE false))))
  (testing "Tab moves it in, and Shift+Tab out"
    (is (= [[:indent ["a0000001b" "b0000002d"]]] (press KeyCodes.TAB false)))
    (is (= [[:unindent ["a0000001b" "b0000002d"]]] (press KeyCodes.TAB true)))))


(deftest the-arrows-on-the-daily-notes
  (let [sent  (atom [])
        saved @rf-db/app-db]
    (reset! rf-db/app-db {:current-route     {:data {:name :home}}
                          :daily-notes/items ["01-05-2026" "01-04-2026"]})
    (try
      (with-redefs [rf/dispatch #(swap! sent conj %)]
        (listeners/key-down! #js {:keyCode         KeyCodes.DOWN
                                  :target          js/document.body
                                  :getBrowserEvent (constantly #js {})
                                  :preventDefault  (fn [])}))
      (testing "go into the day at the top"
        (is (= [[:editing/first-child "01-05-2026"]] @sent)))
      (finally
        (reset! rf-db/app-db saved)))))
