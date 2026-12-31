(ns athens.features.my-tokens.view-test
  "What the card of your tokens draws and sends."
  (:require
    [athens.card-stage              :as stage]
    [athens.features.my-tokens.view :as view]
    [cljs.test                      :refer-macros [async deftest is testing]]))


(def ^:private tokens
  [{:token/uid "t-1" :token/prefix "ath_aaa" :token/display-name "Backup" :token/access :read :token/status :active :token/last-used-at "2020-01-31T12:00:00Z"}
   {:token/uid "t-2" :token/prefix "ath_bbb" :token/access :write :token/status :revoked}])


(deftest the-card
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (stage/drawn
               [view/card]
               (fn [el]
                 (testing "asks for your tokens when it appears"
                   (is (= [[:get "/tokens" nil]] (stage/request))))
                 (testing "reads what the server sends"
                   (is (= {:token/access :write :token/status :active}
                          ((:read (first @stage/asked)) {:access "write" :status "active"}))))
                 (-> (stage/answer! "/tokens" tokens)
                     (.then (fn []
                              (testing "says how many there are, and shows each"
                                (is (re-find #"2 tokens" (stage/text el)))
                                (is (re-find #"Backupath_aaareadactiveLast used: 31. January 2020" (stage/text el)))
                                (is (re-find #"ath_bbbath_bbbread and writerevokedNever used" (stage/text el))))
                              (testing "offers to revoke a token that is not revoked"
                                (is (= 1 (count (stage/named el "button" "Revoke")))))
                              (reset! stage/asked [])
                              (stage/click! el "Revoke")))
                     (.then #(stage/answer! "/tokens/t-1" nil))
                     (.then (fn []
                              (testing "revokes, and asks for the tokens again"
                                (is (= [[:delete "/tokens/t-1" nil] [:get "/tokens" nil]] (stage/request))))
                              (stage/set!* (first (stage/all el "input")) "Script")))
                     (.then #(stage/set!* (first (stage/all el "select[aria-label='What the token may do']")) "write"))
                     (.then (fn []
                              (reset! stage/asked [])
                              (stage/click! el "Create Token")))
                     (.then (fn []
                              (testing "makes a token with that name and access"
                                (is (= [[:post "/tokens" {:display-name "Script" :access :write}]] (stage/request))))
                              (stage/refuse! "/tokens" "Too many.")))
                     (.then (fn []
                              (testing "says why the server refused"
                                (is (stage/own? "Too many." "my-tokens"))
                                (is (re-find #"Too many\." (stage/text el))))
                              (stage/click! el "Create Token")))
                     (.then (fn []
                              (testing "takes the message away at the next change"
                                (is (not (re-find #"Too many" (stage/text el)))))
                              (stage/answer! "/tokens" {:token/value "ath_secret"})))
                     (.then (fn []
                              (testing "shows the new token"
                                (is (re-find #"It is shown once\." (stage/text el)))
                                (is (re-find #"ath_secret" (stage/text el))))
                              (testing "and asks for the tokens again"
                                (is (= [:get "/tokens" nil] (last (stage/request)))))
                              (stage/click! el "Dismiss")))
                     (.then (fn []
                              (testing "shows the token once: not after it is dismissed"
                                (is (not (re-find #"ath_secret|shown again" (stage/text el)))))
                              (stage/refuse! "/tokens" "No tokens now.")))
                     (.then (fn []
                              (testing "says why there are no tokens"
                                (is (re-find #"No tokens now\." (stage/text el))))
                              (stage/click! el "Revoke")))
                     (.then (fn []
                              (testing "takes that message away at the next revoke"
                                (is (not (re-find #"No tokens now" (stage/text el)))))
                              (stage/refuse! "/tokens/t-1" "Not this one.")))
                     (.then #(testing "says why a token was not revoked"
                               (is (re-find #"Not this one\." (stage/text el))))))))))))
