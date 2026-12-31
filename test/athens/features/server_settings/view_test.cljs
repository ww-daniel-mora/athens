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


(defn- fields
  "Each field, as its name, what is in it, and what it says when it is empty."
  [el]
  (mapv (fn [field] [(stage/text (.-previousElementSibling (.-parentElement field))) (.-value field) (.-placeholder field)])
        (stage/all el "input:not([type=checkbox])")))


(defn- ways-back
  [el]
  (mapv #(.getAttribute % "aria-label") (stage/all el "button[aria-label]")))


(def ^:private set-up
  {:version "9.8.7" :assets-backend "s3" :upload-limit-bytes (* 7 1024 1024) :metrics-enabled true
   :health {:datascript true :secure-store true}
   :ai-services {:language-model "noAnswer" :transcription "answers" :embeddings "refusesKey"}
   :setup {:language-model {:model "big" :address "http://llama:8080/v1" :has-key true :text-cleanup true :page-suggestions false :ask true
                            :changed ["textCleanup" "address"] :choices []}
           :transcription  {:model "ears" :address "http://speech:8080/v1" :has-key false :changed [] :choices []}
           :embeddings     {:model "near" :address "http://vectors:8080/v1"}
           :single-sign-on {:address "https://idp.example.com" :sign-up true}
           :directory      {:kind "ldap" :address "ldap://people:3890"}
           :email          {:address "smtp://mail:587" :sender "athens@example.com" :public-url "https://athens.example.com" :username "a"
                            :has-password true :changed ["password"]}
           :files          {:address "http://garage:3900" :bucket "assets"}
           :notes          {:address "http://fluree:8090" :ledger "first"}
           :encrypted      true}})


(def ^:private all-off
  {:assets-backend "disk" :upload-limit-bytes (* 25 1024 1024)
   :ai-services {:language-model "off" :transcription "off" :embeddings "off"}
   :setup {:language-model {:changed [] :choices []} :transcription {:changed [] :choices []} :email {:changed []}
           :files {:address nil :bucket nil} :encrypted false}})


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
                       (is (= [["Address" "http://llama:8080/v1" ""] ["Model" "big" ""] ["Key" "" "Set"]
                               ["Address" "http://speech:8080/v1" ""] ["Model" "ears" ""] ["Key" "" "None"]]
                              (fields el)))
                       (is (= [["Ask" true] ["Clean up" true] ["New pages" false]]
                              (filterv (comp some? second) (map (fn [[label on?]] [label on?])
                                                                (for [input (stage/all el "input[type=checkbox]")]
                                                                  [(stage/text (.closest input "label")) (.-checked input)])))))
                       (is (= [["Language model" []]
                               ["Dictation" []]
                               ["Search by meaning" [["Model" "near"] ["Address" "http://vectors:8080/v1"]]]
                               [nil []]]
                              (cards el))))
                     (testing "offer a way back for what was changed here, and for nothing else"
                       (is (= ["Address: use the configured value" "Clean up: use the configured value"] (ways-back el))))
                     (testing "say whether it answers"
                       (is (re-find #"Does not answer.*Dictation.*Answers.*Refuses the key" (stage/text el))))
                     (testing "lead to how to change it"
                       (is (= ["How to change these"] (mapv stage/text (stage/all el "a"))))))
                   all-off
                   (fn [el]
                     (testing "say that a model is off, and no more"
                       (is (= [["Language model" []] ["Dictation" []] ["Search by meaning" []] [nil []]] (cards el)))
                       (is (= 3 (count (re-seq #"Off" (stage/text el)))))
                       (is (= [] (fields el))))
                     (testing "have no Ask where it cannot work"
                       (is (= ["Clean up" "New pages"] (mapv stage/text (stage/all el "label:has(input)")))))))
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
                                       ["Email" []]
                                       [nil []]]
                                      (cards el)))
                               (is (= [["Server" "smtp://mail:587" ""] ["Sender" "athens@example.com" ""] ["Username" "a" ""] ["Password" "" "Set"]
                                       ["Athens address" "https://athens.example.com" ""]]
                                      (fields el)))
                               (is (= ["Password: use the configured value"] (ways-back el)))))
                           all-off
                           (fn [el]
                             (testing "leave out what there is not"
                               (is (= [["Notes" [["Fluree" "In memory only"] ["Encrypted" "No"]]]
                                       ["Files" [["Kept in" "The server's disk"] ["Largest file" "25 MB"]]]
                                       ["Email" []]
                                       [nil []]]
                                      (cards el)))
                               (is (= 1 (count (re-seq #"Off" (stage/text el))))))))))))))


(defn- type!
  "Types into field `n` and presses Enter."
  [el n text]
  (let [field (nth (stage/all el "input:not([type=checkbox])") n)]
    (-> (stage/set!* field text)
        (.then #(do (.dispatchEvent field (js/KeyboardEvent. "keydown" #js {:key "Enter" :bubbles true}))
                    (stage/tick))))))


(defn- changed-to
  "What the last change of the setup asked for."
  []
  (last (keep (fn [[method path body]] (when (= [:patch "/admin/instance/setup"] [method path]) body)) (stage/request))))


(deftest changing-the-setup
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (-> (stage/drawn
                   [view/models]
                   (fn [el]
                     (-> (stage/answer! "/admin/instance" set-up)
                         (.then #(reduce (fn [p [n text body]]
                                           (.then p (fn []
                                                      (.then (type! el n text)
                                                             (fn []
                                                               (testing "sends each field by itself, under its service"
                                                                 (is (= body (changed-to)))))))))
                                         (js/Promise.resolve)
                                         [[0 "http://new/v1" {:language-model {:address "http://new/v1"}}]
                                          [1 "small" {:language-model {:model "small"}}]
                                          [2 "hunter2" {:language-model {:key "hunter2"}}]
                                          [3 "http://other/v1" {:transcription {:address "http://other/v1"}}]
                                          [4 "nose" {:transcription {:model "nose"}}]
                                          [5 "hunter3" {:transcription {:key "hunter3"}}]]))
                         (.then #(flip! el 0))
                         (.then #(is (= {:language-model {:ask false}} (changed-to))))
                         (.then #(some-> (first (stage/all el "button[aria-label]")) .click))
                         (.then stage/tick)
                         (.then #(testing "goes back to the configuration with nil"
                                   (is (= {:language-model {:address nil}} (changed-to)))))
                         (.then #(stage/refuse! "/admin/instance/setup" "No such address."))
                         (.then #(testing "says why the server refused, once"
                                   (is (stage/own? {:service :language-model :detail "No such address."} "server-settings"))
                                   (is (= ["No such address."] (mapv stage/text (stage/all el "[role=alert]"))))))
                         (.then #(flip! el 1))
                         (.then #(is (= [] (stage/all el "[role=alert]"))))
                         (.then #(stage/answer! "/admin/instance/setup"
                                                (assoc-in (:setup set-up) [:language-model :text-cleanup] false)))
                         (.then #(testing "shows what the server answers, and asks what answers and what there is now"
                                   (is (false? (.-checked (nth (stage/all el "input[type=checkbox]") 1))))
                                   (is (= [[:get "/admin/instance" nil] [:get "/auth/session" nil]] (take-last 2 (stage/request))))))
                         (.then #(stage/answer! "/auth/session" {:user stage/ada :transcription-enabled true}))
                         (.then #(testing "so that this browser offers what there is"
                                   (is (session/can? @rf-db/app-db :dictation)))))))
                 (.then #(stage/drawn
                           [view/storage]
                           (fn [el]
                             (-> (stage/answer! "/admin/instance" all-off)
                                 (.then (fn [] (type! el 1 "a@example.com")))
                                 (.then (fn [] (is (= {:email {:sender "a@example.com"}} (changed-to)))))
                                 (.then (fn [] (type! el 0 "smtp://mail:587")))
                                 (.then (fn []
                                          (testing "sends no address of Athens that is not https"
                                            (is (= {:email {:address "smtp://mail:587"}} (changed-to)))))))))))))))


(def ^:private two-providers
  "The setup with another language model in use."
  (update-in set-up [:setup :language-model] merge
             {:model "w" :address "https://words/v1" :has-key true :provider "p1" :changed ["address"]
              :providers [{:id nil :name nil :model "big" :address "http://llama:8080/v1" :has-key true}
                          {:id "p1" :name "Words" :model "w" :address "https://words/v1" :has-key true}
                          {:id "p2" :name "Tales" :model "t" :address "https://tales/v1" :has-key false}]}))


(deftest the-providers-of-a-model
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (stage/drawn
               [view/models]
               (fn [el]
                 (let [select #(first (stage/all el "select"))
                       newest #(last (stage/request))]
                   (-> (stage/answer! "/admin/instance" set-up)
                       (.then #(testing "are no choice while there is one"
                                 (is (nil? (select)))
                                 (is (= 2 (count (stage/named el "button" "Add provider"))) "but another can be added")
                                 (is (= [] (stage/named el "button" "Remove")))))
                       (.then #(stage/answer! "/admin/instance" two-providers))
                       (.then #(testing "are listed, and the one in use is chosen"
                                 (is (= ["Server default · big" "Words · w" "Tales · t"] (mapv stage/text (stage/all el "option"))))
                                 (is (= "p1" (.-value (select))))
                                 (is (= [["Address" "https://words/v1" ""] ["Model" "w" ""] ["Key" "" "Set"]] (take 3 (fields el))))))
                       (.then #(testing "have no way back for what was changed over the configuration"
                                 (is (= [] (ways-back el)))))
                       (.then #(stage/set!* (select) "p2"))
                       (.then #(testing "are switched by choosing"
                                 (is (= [:patch "/admin/instance/setup" {:language-model {:provider "p2"}}] (newest)))))
                       (.then #(stage/set!* (select) ""))
                       (.then #(testing "and the one of the configuration is nil"
                                 (is (= [:patch "/admin/instance/setup" {:language-model {:provider nil}}] (newest)))))
                       (.then #(type! el 1 "w2"))
                       (.then #(testing "are changed by themselves"
                                 (is (= [:patch "/admin/instance/setup/providers/p1" {:model "w2"}] (newest)))))
                       (.then #(type! el 2 "hunter2"))
                       (.then #(is (= [:patch "/admin/instance/setup/providers/p1" {:key "hunter2"}] (newest))))
                       (.then #(stage/click! el "Remove"))
                       (.then #(stage/click! js/document.body "Remove" 1))
                       (.then #(testing "are removed after a question"
                                 (is (= [:delete "/admin/instance/setup/providers/p1" nil] (newest)))))
                       (.then #(stage/refuse! "/admin/instance/setup/providers/p1" "There is no such provider."))
                       (.then #(testing "say why the server refused"
                                 (is (= ["There is no such provider."] (mapv stage/text (stage/all el "[role=alert]"))))))))))))))


(deftest adding-a-provider
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (stage/drawn
               [view/models]
               (fn [el]
                 (-> (stage/answer! "/admin/instance"
                                    (assoc-in set-up [:setup :transcription :choices] [{:name "Words" :address "https://words/v1" :model "w"}]))
                     (.then #(stage/click! el "Add provider" 1))
                     (.then #(stage/set!* (last (stage/all js/document "[role=dialog] input")) "hunter2"))
                     (.then #(stage/click! js/document.body "Add"))
                     (.then #(testing "sends one that Athens knows, with its key, for the service of the card"
                               (is (= [:post "/admin/instance/setup/providers"
                                       {:service "transcription" :name "Words" :address "https://words/v1" :model "w" :key "hunter2"}]
                                      (last (stage/request)))))))))))))
