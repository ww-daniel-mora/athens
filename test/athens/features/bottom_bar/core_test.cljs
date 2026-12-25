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
    (is (nil? (bar false false false)))))


(deftest showing-today
  (testing "is the daily notes feed"
    (is (bottom-bar/today? {:route-name :home} today)))
  (testing "is today's own page, found by uid or by title"
    (is (bottom-bar/today? {:route-name :page :page-uid "08-04-2026"} today))
    (is (bottom-bar/today? {:route-name :page-by-title :page-title "August 04, 2026"} today)))
  (testing "is not another page, another day or a place without a page"
    (is (not (bottom-bar/today? {:route-name :page :page-uid "08-03-2026"} today)))
    (is (not (bottom-bar/today? {:route-name :page-by-title :page-title "Reading list"} today)))
    (is (not (bottom-bar/today? {:route-name :pages} today)))
    (is (not (bottom-bar/today? {:route-name :graph} {})))))


(deftest labelling-the-badge
  (testing "shows nothing for zero"
    (is (nil? (bottom-bar/unread-label 0))))
  (testing "shows the number up to 99"
    (is (= "1" (bottom-bar/unread-label 1)))
    (is (= "99" (bottom-bar/unread-label 99))))
  (testing "shows 99+ above that"
    (is (= "99+" (bottom-bar/unread-label 100)))))
