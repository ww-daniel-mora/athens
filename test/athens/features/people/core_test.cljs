(ns athens.features.people.core-test
  "What `people` promises. Uses only its public functions."
  (:require
    [athens.features.people.core :as people]
    [athens.features.session.core :as session]
    [cljs.test                   :refer-macros [are deftest is testing use-fixtures]]
    [re-frame.core               :as rf]
    [re-frame.db                 :as rf-db]
    [reagent.core                :as r]))


(def ^:private saved-state (atom nil))


(use-fixtures :each
  {:before (fn []
             (reset! saved-state @rf-db/app-db)
             (rf/clear-subscription-cache!))
   :after  (fn []
             (reset! rf-db/app-db @saved-state)
             (rf/clear-subscription-cache!))})


(def ^:private ada
  {:user/uid "3f9c1a20-ada" :user/display-name "Ada Lovelace"})


(def ^:private grace
  {:user/uid "8b2e7d44-grace" :user/display-name "grace"})


(defn- state
  "An app state with `me` signed in and these accounts. The old name setting of the
  browser holds another name."
  [me accounts]
  (session/account-changed {:users/directory accounts
                            :athens/persist  {:settings {:username "Zeus"}}}
                           me))


(defn- follow
  "Runs `changes!` one by one and returns every answer that a view got from `ask`."
  [ask changes!]
  (let [answers (atom [])
        view    (r/track! #(swap! answers conj (ask)))]
    (r/flush)
    (doseq [change! changes!]
      (change!)
      (r/flush))
    (r/dispose! view)
    @answers))


(deftest asking-who-is-signed-in
  (testing "gives the name of the account"
    (is (= "Ada Lovelace" (people/me (state ada [ada grace]))))
    (reset! rf-db/app-db (state ada [ada grace]))
    (is (= "Ada Lovelace" (people/me))))

  (testing "is nil when nobody is signed in"
    (is (nil? (people/me {})))
    (is (nil? (people/me (state nil [ada]))))
    (reset! rf-db/app-db (state nil [ada]))
    (is (nil? (people/me))))

  (testing "a view follows the answer"
    (reset! rf-db/app-db (state nil []))
    (is (= [nil "Ada Lovelace" "Ada King" nil "Ada Lovelace"]
           (follow people/me
                   [#(swap! rf-db/app-db session/account-changed ada)
                    #(swap! rf-db/app-db assoc :unrelated 1)
                    #(swap! rf-db/app-db session/account-changed (assoc ada :user/display-name "Ada King"))
                    #(swap! rf-db/app-db session/logged-out)
                    #(swap! rf-db/app-db assoc :unrelated 2)
                    #(swap! rf-db/app-db session/account-changed ada)])))))


(deftest asking-for-everyone
  (testing "gives the names of all accounts, in the order of the list, as a vector"
    (doseq [accounts [[ada grace] [grace ada]]]
      (let [expected (mapv {ada "Ada Lovelace" grace "grace"} accounts)]
        (is (= expected (people/everyone (state ada accounts))))
        (is (vector? (people/everyone (state ada accounts))))
        (reset! rf-db/app-db (state ada accounts))
        (rf/clear-subscription-cache!)
        (is (= expected (people/everyone)))
        (is (vector? (people/everyone))))))

  (testing "gives every account, also when two have the same name"
    (let [accounts (mapv #(hash-map :user/uid (str %1) :user/display-name %2) (range) ["Ada" "Bo" "Ada" "Cy" "Di" "Eve"])]
      (is (= ["Ada" "Bo" "Ada" "Cy" "Di" "Eve"] (people/everyone (state ada accounts))))))

  (testing "gives an empty vector before the list is there"
    (is (= [] (people/everyone {})))
    (is (vector? (people/everyone {})))
    (reset! rf-db/app-db {})
    (rf/clear-subscription-cache!)
    (is (= [] (people/everyone))))

  (testing "a view follows the answer"
    (reset! rf-db/app-db {})
    (rf/clear-subscription-cache!)
    (is (= [[] ["grace"] ["grace" "Ada Lovelace"] ["Ada Lovelace"] []]
           (follow people/everyone
                   [#(swap! rf-db/app-db assoc :users/directory [grace])
                    #(swap! rf-db/app-db assoc :unrelated 1)
                    #(swap! rf-db/app-db update :users/directory conj ada)
                    #(swap! rf-db/app-db assoc :users/directory [ada])
                    #(swap! rf-db/app-db dissoc :users/directory)])))))


(deftest the-name-of-an-account
  (testing "is found by its id"
    (is (= "grace" (people/name-of (state ada [ada grace]) "8b2e7d44-grace")))
    (reset! rf-db/app-db (state ada [ada grace]))
    (is (= "grace" (people/name-of "8b2e7d44-grace"))))

  (testing "is nil for an account that is not in the list, for nil, and before there is a list"
    (is (nil? (people/name-of (state ada [ada]) "8b2e7d44-grace")))
    (is (nil? (people/name-of (state ada [ada]) nil)))
    (is (nil? (people/name-of {} "3f9c1a20-ada"))))

  (testing "a view follows the answer"
    (reset! rf-db/app-db {})
    (rf/clear-subscription-cache!)
    (is (= [nil "Ada Lovelace" "Ada King"]
           (follow #(people/name-of "3f9c1a20-ada")
                   [#(swap! rf-db/app-db assoc :users/directory [grace ada])
                    #(swap! rf-db/app-db assoc :unrelated 1)
                    #(swap! rf-db/app-db assoc :users/directory [(assoc ada :user/display-name "Ada King")])])))))


(deftest the-photos-of-people
  (let [with-photo #(assoc % :user/photo %2)
        address    #(str "/api/v1/users/" % "/photos/" %2)]
    (testing "are addresses by name, of those who have one"
      (is (= {"Ada Lovelace" (address "3f9c1a20-ada" "p1")}
             (people/photos (state ada [(with-photo ada "p1") grace]))))
      (is (= {} (people/photos (state ada [ada grace]))))
      (is (= {} (people/photos {}))))
    (testing "leave out a name that two accounts have"
      (is (= {"grace" (address "8b2e7d44-grace" "p2")}
             (people/photos (state ada [(with-photo ada "p1") (assoc ada :user/uid "other") (with-photo grace "p2")])))))
    (testing "a view follows the answer"
      (reset! rf-db/app-db {})
      (rf/clear-subscription-cache!)
      (is (= [{} {"grace" (address "8b2e7d44-grace" "p1")} {"grace" (address "8b2e7d44-grace" "p2")} {}]
             (follow people/photos
                     [#(swap! rf-db/app-db assoc :users/directory [(with-photo grace "p1")])
                      #(swap! rf-db/app-db assoc :unrelated 1)
                      #(swap! rf-db/app-db assoc :users/directory [(with-photo grace "p2")])
                      #(swap! rf-db/app-db assoc :users/directory [grace])]))))))


(deftest asking-the-server
  (let [restore (rf/make-restore-fn)
        asked   (atom [])]
    (rf/reg-fx :api #(swap! asked conj %))
    (try
      (reset! rf-db/app-db {:users/directory [ada]})
      (rf/dispatch-sync (people/load))
      (let [{:keys [path all? read on-success on-failure]} (peek @asked)]
        (testing "asks for all the active accounts"
          (is (= ["/users" true] [path all?]))
          (is (= grace (read {:uid "8b2e7d44-grace" :displayName "grace"}))))
        (testing "keeps the list when there is no answer"
          (rf/dispatch-sync (conj on-failure {:status 0}))
          (is (= ["Ada Lovelace"] (people/everyone @rf-db/app-db))))
        (testing "takes the list over"
          (rf/dispatch-sync (conj on-success [grace ada]))
          (is (= ["grace" "Ada Lovelace"] (people/everyone @rf-db/app-db))))
        (testing "takes over your own name, and makes nobody of who is not signed in"
          (is (nil? (people/me @rf-db/app-db)))
          (reset! rf-db/app-db (state (assoc ada :user/role :admin) [ada]))
          (rf/dispatch-sync (conj on-success [grace (assoc ada :user/display-name "Ada King")]))
          (is (= (assoc ada :user/display-name "Ada King" :user/role :admin) (session/me @rf-db/app-db)))
          (rf/dispatch-sync (conj on-success [grace]))
          (is (= "Ada King" (people/me @rf-db/app-db)))))
      (finally (restore)))))


(deftest writing-the-page-of-a-person
  (testing "the title is @ and the name"
    (is (= "@Ada" (people/page "Ada")))
    (is (= "@Ada Lovelace 2" (people/page "Ada Lovelace 2"))))
  (testing "the title for nil is @"
    (is (= "@" (people/page nil))))
  (testing "the link is to that page"
    (is (= "[[@Ada]]" (people/link "Ada")))
    (is (= "[[@Ada Lovelace 2]]" (people/link "Ada Lovelace 2"))))
  (testing "the link for nil is to @"
    (is (= "[[@]]" (people/link nil)))))


(deftest reading-the-name-in-a-link
  (testing "gives the name of a text that is one link to the page of a person"
    (are [expected text] (= expected (people/name-in text))
      "Ada"           "[[@Ada]]"
      "Ada Lovelace"  "[[@Ada Lovelace]]"
      "Ada [[B]]"     "[[@Ada [[B]]]]"
      "Ada ((a1b2))"  "[[@Ada ((a1b2))]]"
      " Ada "         "[[@ Ada ]]"))
  (testing "is nil for any other text"
    (are [text] (nil? (people/name-in text))
      nil
      ""
      "Ada"
      "@Ada"
      "[[Ada]]"
      "[[ada@example.org]]"
      "[[@]]"
      "#[[@Ada]]"
      "#@Ada"
      "((@Ada))"
      "[[@Ada]"
      "see [[@Ada]]"
      "[[@Ada]] and [[@Grace]]"))
  (testing "is nil when there is white space around the link"
    (are [text] (nil? (people/name-in text))
      " [[@Ada]]"
      "[[@Ada]] "
      "[[@Ada]]\n")))


(deftest reading-who-a-text-names
  (let [accounts (mapv #(hash-map :user/uid (str "7c1d" %1) :user/display-name %2)
                       (range)
                       ["Linus 2" "grace" "Ada" "Ada Lovelace" "grace"])
        app      (state ada accounts)
        names    #(people/mentioned app % nil)]
    (testing "gives the names of the people whose page a text links to, in the order of the accounts"
      (is (= ["Linus 2" "Ada Lovelace"] (names "ask [[@Ada Lovelace]] and [[@Linus 2]]")))
      (is (= ["Ada"] (names "[[@Ada]]"))))
    (testing "gives a name once for each account, however often the text has the link"
      (is (= ["grace" "grace"] (names "[[@grace]] [[@grace]]"))))
    (testing "finds the link anywhere in the text"
      (is (= ["Ada"] (names "#[[@Ada]]")))
      (is (= ["Ada"] (names "a `[[@Ada]]` in code")))
      (is (= ["Ada"] (names "[[see [[@Ada]] here]]"))))
    (testing "gives an empty vector when the text names nobody"
      (are [text] (= [] (names text))
        ""
        "Ada"
        "@Ada"
        "[[Ada]]"
        "[[@ada]]"
        "[[@Ada Love]]"
        "[[@Ada ]]"
        "[[@Zeus]]")
      (is (vector? (names "nobody"))))
    (testing "gives an empty vector before the list of accounts is there"
      (is (= [] (people/mentioned {} "[[@Ada]]" nil))))
    (testing "leaves out the one it is told to, and no other"
      (is (= ["Ada Lovelace"] (people/mentioned app "[[@Ada]] [[@Ada Lovelace]]" "Ada")))
      (is (= ["Ada" "Ada Lovelace"] (people/mentioned app "[[@Ada]] [[@Ada Lovelace]]" "Ada Love")))
      (is (= [] (people/mentioned app "[[@grace]]" "grace"))))))
