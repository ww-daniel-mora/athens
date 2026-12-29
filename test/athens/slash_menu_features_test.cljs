(ns athens.slash-menu-features-test
  "What rewriting adds to the slash menu, and what its entries do."
  (:require
    [athens.features.rewriting.core :as rewriting]
    [athens.features.session.core   :as session]
    [cljs.test                      :refer-macros [deftest is testing]]))


(def ^:private command @#'rewriting/command)


(defn- captions
  [app]
  (map :caption ((:entries command) app)))


(deftest the-entries-of-rewriting
  (testing "come after Attachment"
    (is (= "Attachment" (:after command))))
  (testing "are Clean up and Summarize, in this order"
    (is (= ["Clean up" "Summarize"] (captions (session/signed-in {} {:text-cleanup-enabled true})))))
  (testing "are not there without a server that can"
    (is (empty? (captions {}))))
  (testing "do what they say"
    (let [done (atom [])]
      (with-redefs [rewriting/clean-up!  #(swap! done conj [:clean-up %])
                    rewriting/summarize! #(swap! done conj [:summarize %])]
        ((:run! command) {:uid "u1" :text "buy milk "} "Clean up")
        ((:run! command) {:uid "u1" :text "buy milk "} "Summarize"))
      (is (= [[:clean-up "u1"] [:summarize "u1"]] @done)))))
