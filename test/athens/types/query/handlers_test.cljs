(ns athens.types.query.handlers-test
  (:require
    [athens.common-db            :as common-db]
    [athens.db                   :as db]
    [athens.types.query.handlers :as handlers]
    [cljs.test                   :refer-macros [deftest is testing]]
    [datascript.core             :as d]
    [re-frame.core               :as rf]))


(deftest converting-a-block-to-a-query
  (let [sent (atom [])]
    (with-redefs [db/dsdb (common-db/create-conn)]
      (d/transact! db/dsdb [{:block/uid "f00dfacade" :block/string "" :block/order "a0"}])
      (testing "can be tried again after the write threw"
        (with-redefs [rf/dispatch-sync (fn [_] (throw (js/Error. "broken")))]
          (is (thrown-with-msg? js/Error #"broken" (handlers/convert-block-to-query! {:block/uid "f00dfacade"}))))
        (with-redefs [rf/dispatch-sync #(swap! sent conj %)]
          (handlers/convert-block-to-query! {:block/uid "f00dfacade"}))
        (is (= [:resolve-transact-forward] (map first @sent)))))))
