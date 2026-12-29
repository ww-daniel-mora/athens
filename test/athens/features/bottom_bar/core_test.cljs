(ns athens.features.bottom-bar.core-test
  "What the bottom bar promises. Uses only its public functions."
  (:require
    [athens.features.bottom-bar.core :as bottom-bar]
    [cljs.test                       :refer-macros [deftest is testing]]))


(def ^:private today {:uid "08-04-2026" :title "August 04, 2026"})


(defn- bar
  [coarse? narrow? editing-block?]
  (bottom-bar/bar {:coarse? coarse? :narrow? narrow? :editing-block? editing-block?}))


(deftest choosing-the-bar
  (testing "is the editing bar while a block is edited with a coarse pointer, at any width"
    (is (= :editing (bar true true true)))
    (is (= :editing (bar true false true))))
  (testing "is the navigation bar on any other narrow screen"
    (is (= :navigation (bar true true false)))
    (is (= :navigation (bar false true true)))
    (is (= :navigation (bar false true false))))
  (testing "is nothing on any other wide screen"
    (is (nil? (bar true false false)))
    (is (nil? (bar false false true)))
    (is (nil? (bar false false false))))
  (testing "is that of the theme on a wide screen, unless a block is edited with a coarse pointer"
    (let [with-parts #(bottom-bar/bar {:coarse? %1 :narrow? %2 :editing-block? %3 :parts? true})]
      (is (= :parts (with-parts false false false)))
      (is (= :parts (with-parts false false true)))
      (is (= :parts (with-parts true false false)))
      (is (= :editing (with-parts true false true)))
      (is (= :navigation (with-parts false true false))))))


(deftest showing-today
  (testing "is the daily notes feed, unless it starts at another day"
    (is (bottom-bar/today? {:route-name :home} today))
    (is (bottom-bar/today? {:route-name :home :feed-start "08-04-2026"} today))
    (is (not (bottom-bar/today? {:route-name :home :feed-start "08-03-2026"} today))))
  (testing "is today's own page, found by uid or by title"
    (is (bottom-bar/today? {:route-name :page :page-uid "08-04-2026"} today))
    (is (bottom-bar/today? {:route-name :page-by-title :page-title "August 04, 2026"} today)))
  (testing "is not another page, another day or a place without a page"
    (is (not (bottom-bar/today? {:route-name :page :page-uid "08-03-2026"} today)))
    (is (not (bottom-bar/today? {:route-name :page-by-title :page-title "Reading list"} today)))
    (is (not (bottom-bar/today? {:route-name :pages} today)))
    (is (not (bottom-bar/today? {:route-name :graph} {})))))


(deftest being-in-the-editing-bar
  (testing "is so for the bar and what is in it, and not for the rest of the page"
    (let [page (js/document.createElement "main")]
      (set! (.-innerHTML page) "<div class='editing-bar'><button></button></div><p></p>")
      (is (= [true true false]
             (map #(bottom-bar/in-editing-bar? (.querySelector page %)) [".editing-bar" "button" "p"]))))))
