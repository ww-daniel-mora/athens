(ns athens.lib.wire.core-test
  "What the names of the API promise."
  (:require
    [athens.lib.wire.core :as wire]
    [clojure.test         :refer [deftest is testing]]))


(deftest public-names
  (testing "have no namespace, dash or question mark"
    (is (= {:uid "u" :displayName "Ann" :active true}
           (wire/public {:user/uid "u" :user/display-name "Ann" :user/active? true}))))
  (testing "are used at every depth"
    (is (= {:data [{:children [{:open false}]}] :meta {:nextCursor nil}}
           (wire/public {:data [{:block/children [{:block/open? false}]}] :meta {:next-cursor nil}}))))
  (testing "leave what people wrote alone, also as a key"
    (is (= {:properties {"due-date?" {:string "a-b"}}}
           (wire/public {:block/properties {"due-date?" {:block/string "a-b"}}}))))
  (testing "make text of keywords"
    (is (= {:role "admin" :type "block/new"} (wire/public {:user/role :admin :op/type :block/new})))))


(deftest internal-names
  (testing "are those of the code"
    (is (= {:display-name "Ann" :invite-token "t"} (wire/internal {:displayName "Ann" :inviteToken "t"}))))
  (testing "can have a namespace"
    (is (= {:user/display-name "Ann"} (wire/internal "user" {:displayName "Ann"})))
    (is (= [{:user/uid "u"}] (wire/internal "user" [{:uid "u"}]))))
  (testing "come back from public names"
    (let [invite {:invite/uid "i" :invite/email-last-error-code nil :invite/created-at "2026-01-01T00:00:00Z"}]
      (is (= invite (wire/internal "invite" (wire/public invite)))))))
