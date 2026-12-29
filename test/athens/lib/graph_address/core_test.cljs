(ns athens.lib.graph-address.core-test
  "What the addresses of graphs promise. Uses only the public functions."
  (:require
    [athens.lib.graph-address.core :as graph-address]
    [cljs.test                     :refer-macros [deftest is testing]]))


(deftest the-root-of-a-path
  (testing "is the start of it for a graph with an address of its own"
    (is (= "/g/k7m2" (graph-address/root "/g/k7m2/")))
    (is (= "/g/k7m2" (graph-address/root "/g/k7m2")))
    (is (= "/g/k7m2" (graph-address/root "/g/k7m2/api/v1/pages"))))
  (testing "is empty for the first graph"
    (is (= "" (graph-address/root "/"))))
  (testing "is empty for every other path"
    (doseq [path ["/g/" "/g" "/graph/k7m2/" "/x/g/k7m2/" "/g/K7_m/"]]
      (is (= "" (graph-address/root path)) path))))


(deftest the-current-root
  (testing "is the root of the page that the browser shows"
    (let [before (.. js/window -location -pathname)]
      (try
        (.replaceState js/history nil "" "/g/k7m2/#/page/abc")
        (is (= "/g/k7m2" (graph-address/current-root)))
        (finally (.replaceState js/history nil "" before))))))
