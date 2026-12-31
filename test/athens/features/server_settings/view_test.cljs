(ns athens.features.server-settings.view-test
  "What the sections of the server in Settings draw and send."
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


(defn- cards
  "Each card, as its title and what its lines say."
  [el]
  (mapv (fn [card]
          [(some-> (.querySelector card "h4") stage/text)
           (mapv (fn [dt] [(stage/text dt) (stage/text (.-nextElementSibling dt))]) (stage/all card "dt"))])
        (stage/all el ":scope > div")))


(def ^:private set-up
  {:version "9.8.7" :assets-backend "s3" :upload-limit-bytes (* 7 1024 1024) :metrics-enabled true
   :health {:datascript true :secure-store true}
   :ai-services {:language-model "noAnswer" :transcription "answers" :embeddings "refusesKey"}
   :setup {:language-model {:model "big" :address "http://llama:8080/v1" :text-cleanup true :page-suggestions false :ask true}
           :transcription  {:model "ears" :address "http://speech:8080/v1"}
           :embeddings     {:model "near" :address "http://vectors:8080/v1"}
           :single-sign-on {:address "https://idp.example.com" :sign-up true}
           :directory      {:kind "ldap" :address "ldap://people:3890"}
           :email          {:address "smtp://mail:587" :sender "athens@example.com"}
           :files          {:address "http://garage:3900" :bucket "assets"}
           :notes          {:address "http://fluree:8090" :ledger "first"}
           :encrypted      true}})


(def ^:private all-off
  {:assets-backend "disk" :upload-limit-bytes (* 25 1024 1024)
   :ai-services {:language-model "off" :transcription "off" :embeddings "off"}
   :setup {:files {:address nil :bucket nil} :encrypted false}})


(defn- drawn-with
  "Draws `view`, answers it with each of `statuses`, and calls the check beside it."
  [view & statuses-and-checks]
  (stage/drawn
    [view]
    (fn [el]
      (reduce (fn [p [status check]]
                (.then p #(.then (stage/answer! "/admin/instance" status) (fn [] (check el)))))
              (js/Promise.resolve)
              (partition 2 statuses-and-checks)))))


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
                          (drawn-with
                            view/status-card
                            set-up
                            (fn [el]
                              (testing "takes the message away when it asks again"
                                (is (not (re-find #"Not for you" (stage/text el)))))
                              (testing "shows the version"
                                (is (= [[nil [["Version" "9.8.7"]]]] (cards el))))
                              (let [parts    (stage/all el ":scope > div > div:nth-child(2) > div")
                                    services (stage/all el ":scope > div > div:nth-child(3) > div")
                                    color    #(.-color (js/getComputedStyle %))]
                                (testing "shows which parts work"
                                  (is (= ["DataScript" "Change log" "SecureStore" "Metrics on"] (mapv stage/text parts)))
                                  (is (= (color (parts 0)) (color (parts 2)) (color (parts 3))))
                                  (is (not= (color (parts 0)) (color (parts 1)))))
                                (testing "says of each service that runs a model whether it answers"
                                  (is (= ["Language model does not answer" "Dictation answers" "Search by meaning refuses the key"]
                                         (mapv stage/text services)))
                                  (is (= (color (services 0)) (color (services 2))))
                                  (is (distinct? (color (parts 1)) (color (services 0)) (color (services 1)))
                                      "one that fails does not look like one that is off"))))
                            all-off
                            (fn [el]
                              (testing "says which of them are off"
                                (is (re-find #"Language model off.*Dictation off.*Search by meaning off" (stage/text el)))))))))))))


(deftest the-sections-of-the-setup
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (-> (drawn-with
                   view/models
                   set-up
                   (fn [el]
                     (testing "say of each model which it is, where, and what it does"
                       (is (= [["Language model" [["Model" "big"] ["Address" "http://llama:8080/v1"]
                                                  ["Ask" "Yes"] ["Clean up" "Yes"] ["New pages" "No"]]]
                               ["Dictation" [["Model" "ears"] ["Address" "http://speech:8080/v1"]]]
                               ["Search by meaning" [["Model" "near"] ["Address" "http://vectors:8080/v1"]]]
                               [nil []]]
                              (cards el))))
                     (testing "say whether it answers"
                       (is (re-find #"Does not answer.*Dictation.*Answers.*Refuses the key" (stage/text el))))
                     (testing "lead to how to change it"
                       (is (= ["How to change these"] (mapv stage/text (stage/all el "a"))))))
                   all-off
                   (fn [el]
                     (testing "say that a model is off, and no more"
                       (is (= [["Language model" []] ["Dictation" []] ["Search by meaning" []] [nil []]] (cards el)))
                       (is (= 3 (count (re-seq #"Off" (stage/text el))))))))
                 (.then #(drawn-with
                           view/sign-in
                           set-up
                           (fn [el]
                             (testing "say how people get in"
                               (is (= [["Single sign-on" [["Provider" "https://idp.example.com"] ["New people" "Get an account"]]]
                                       ["Directory" [["Kind" "LDAP"] ["Address" "ldap://people:3890"]]]
                                       [nil []]]
                                      (cards el)))))
                           (assoc-in set-up [:setup :single-sign-on :sign-up] false)
                           (fn [el]
                             (testing "say when single sign-on is not enough to get an account"
                               (is (= ["New people" "Need an invite"] (get-in (cards el) [0 1 1])))))
                           all-off
                           (fn [el]
                             (is (= [["Single sign-on" []] ["Directory" []] [nil []]] (cards el)))
                             (is (= 2 (count (re-seq #"Off" (stage/text el))))))))
                 (.then #(drawn-with
                           view/storage
                           set-up
                           (fn [el]
                             (testing "say where notes and files are, and where mail goes out"
                               (is (= [["Notes" [["Fluree" "http://fluree:8090"] ["Ledger" "first"] ["Encrypted" "Yes"]]]
                                       ["Files" [["Kept in" "S3"] ["Address" "http://garage:3900"] ["Bucket" "assets"] ["Largest file" "7 MB"]]]
                                       ["Email" [["Server" "smtp://mail:587"] ["Sender" "athens@example.com"]]]
                                       [nil []]]
                                      (cards el)))))
                           all-off
                           (fn [el]
                             (testing "leave out what there is not"
                               (is (= [["Notes" [["Fluree" "In memory only"] ["Encrypted" "No"]]]
                                       ["Files" [["Kept in" "The server's disk"] ["Largest file" "25 MB"]]]
                                       ["Email" []]
                                       [nil []]]
                                      (cards el)))
                               (is (= 1 (count (re-seq #"Off" (stage/text el))))))))))))))
