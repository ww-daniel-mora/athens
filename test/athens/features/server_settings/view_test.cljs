(ns athens.features.server-settings.view-test
  "What the cards of the parts and of the status draw and send."
  (:require
    [athens.card-stage                    :as stage]
    [athens.features.server-settings.view :as view]
    [athens.features.session.core         :as session]
    [cljs.test                            :refer-macros [async deftest is testing]]
    [re-frame.db                          :as rf-db]))


(def ^:private parts
  [["Queries" :queries] ["Reactions" :reactions] ["Notifications" :notifications]
   ["Properties" :properties] ["Cover Photo" :cover-photo] ["Comments" :comments]])


(defn- switches
  [el]
  (mapv (fn [label] [(stage/text label) (.-checked (.querySelector label "input"))])
        (stage/all el "label")))


(defn- flip!
  [el n]
  (some-> (nth (stage/all el "label input") n nil) .click)
  (stage/tick))


(deftest the-parts-card
  (async done
         (stage/stage
           (stage/signed-in stage/ada {:instance-features {:reactions true :comments true}}) [] done
           (fn []
             (stage/drawn
               [view/parts-card]
               (fn [el]
                 (testing "asks for nothing when it appears"
                   (is (= [] (stage/request))))
                 (testing "has a switch for each part, on where the part is"
                   (is (= (mapv (fn [[label part]] [label (contains? #{:reactions :comments} part)]) parts)
                          (switches el))))
                 (-> (reduce (fn [p n] (.then p #(flip! el n))) (stage/tick) (range 6))
                     (.then (fn []
                              (testing "switches the part of each switch, on or off"
                                (is (= (mapv (fn [[_ part]] [:patch "/admin/features" {part (not (contains? #{:reactions :comments} part))}])
                                             parts)
                                       (stage/request))))
                              (stage/answer! "/admin/features" {:queries true})))
                     (.then (fn []
                              (testing "takes over what the server answers"
                                (is (= {:queries true} (session/parts @rf-db/app-db)))
                                (is (= [true false false false false false] (mapv second (switches el)))))
                              (stage/refuse! "/admin/features" "No such part.")))
                     (.then (fn []
                              (testing "says why the server refused"
                                (is (stage/own? "No such part." "server-settings"))
                                (is (re-find #"No such part\." (stage/text el))))
                              (flip! el 0)))
                     (.then #(testing "takes the message away at the next switch"
                               (is (not (re-find #"No such part" (stage/text el)))))))))))))


(defn- pills
  [el]
  (mapv stage/text (stage/all el "section > div:last-child > div:nth-child(2) > div")))


(deftest the-status-card
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (-> (stage/drawn
                   [view/status-card]
                   (fn [el]
                     (testing "asks for the status when it appears"
                       (is (= [[:get "/admin/instance" nil]] (stage/request))))
                     (-> (stage/refuse! "/admin/instance" "Not for you.")
                         (.then #(testing "says why the server refused"
                                   (is (stage/own? "Not for you." "server-settings"))
                                   (is (re-find #"Not for you\." (stage/text el))))))))
                 (.then (fn []
                          (stage/drawn
                            [view/status-card]
                            (fn [el]
                              (testing "takes the message away when it asks again"
                                (is (not (re-find #"Not for you" (stage/text el)))))
                              (-> (stage/answer! "/admin/instance"
                                                 {:version "9.8.7" :assets-backend "s3" :upload-limit-bytes (* 7 1024 1024)
                                                  :oidc-enabled true :metrics-enabled true :health {:datascript true :secure-store true}
                                                  :ai-services {:language-model "noAnswer" :transcription "answers" :embeddings "refusesKey"}})
                                  (.then (fn []
                                           (testing "shows the version and the storage"
                                             (is (re-find #"9\.8\.7" (stage/text el)))
                                             (is (re-find #"s3 · 7 MB limit" (stage/text el))))
                                           (testing "shows what is set up and working"
                                             (is (= ["OIDC on" "SMTP not configured" "Metrics on" "DataScript" "Change log" "SecureStore"]
                                                    (pills el)))
                                             (let [colors (mapv #(.-color (js/getComputedStyle %))
                                                                (stage/all el "section > div:last-child > div:nth-child(2) > div"))]
                                               (is (= (colors 0) (colors 2) (colors 3) (colors 5)))
                                               (is (= (colors 1) (colors 4)))
                                               (is (not= (colors 0) (colors 1)))))
                                           (testing "says of each service that runs a model whether it answers"
                                             (let [services (stage/all el "section > div:last-child > div:nth-child(3) > div")
                                                   color    #(.-color (js/getComputedStyle %))
                                                   colors   (mapv color services)
                                                   off      (color (second (stage/all el "section > div:last-child > div:nth-child(2) > div")))]
                                               (is (= ["Language model does not answer" "Dictation answers" "Search by meaning refuses the key"]
                                                      (mapv stage/text services)))
                                               (is (= (colors 0) (colors 2)))
                                               (is (distinct? off (colors 0) (colors 1)) "one that fails does not look like one that is off")))
                                           (stage/answer! "/admin/instance" {:ai-services {:language-model "off" :transcription "off" :embeddings "off"}})))
                                  (.then #(testing "says which of them are off"
                                            (is (re-find #"Language model off.*Dictation off.*Search by meaning off" (stage/text el)))))))))))))))
