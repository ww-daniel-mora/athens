(ns athens.features.link-offers.core-test
  "What the offers of links promise. This file plays the server."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.features.link-offers.core     :as link-offers]
    [athens.features.session.core                  :as session]
    [athens.lib.editor-elements.core               :as editor-elements]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [clojure.string                       :as str]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]))


(def ^:private note "a1f3c9e20")
(def ^:private said "The box is hot, and Backup failed.")
(def ^:private in-block (str "Today: " said))
(def ^:private linked "Today: The [box][[Home server]] is hot, and [[Backup]] failed.")


;; `:asked` is what the server was asked, `:told` the messages.
(def ^:private world (atom nil))
(def ^:private before-test (atom nil))


(defn- edit-graph!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(defn- save!
  [text]
  (edit-graph! (graph-ops/build-block-save-op @db/dsdb note text)))


(defn- saved
  []
  (common-db/get-block-string @db/dsdb note))


(defn- outside!
  "Stands in for the server and the messages. Call it inside `run-test-sync`, which takes
  this back."
  []
  (reset! rf-db/app-db {:something "else"})
  (reset! world {:asked [] :told []})
  (save! in-block)
  (rf/reg-fx :api #(swap! world update :asked conj %))
  (rf/reg-fx :toast #(swap! world update :told conj %))
  (rf/reg-event-fx :block/save (fn [_ [_ {:keys [string]}]] (save! string) nil)))


(defn- mention
  [title words sure?]
  (let [start (str/index-of said words)]
    {:title title :start start :end (+ start (count words)) :sure sure?}))


(defn- answer!
  "The server answers its newest question."
  [& mentions]
  (rf/dispatch (conj (:on-success (peek (:asked @world))) {:mentions (vec mentions)})))


(defn- offer!
  []
  (link-offers/look-for! note 7 said)
  (answer! (mention "Home server" "box" false) (mention "Backup" "Backup" true)))


(defn- with-editor
  "Runs `f` with an editor of the block on the page that holds `text`."
  [text f]
  (let [textarea (js/document.createElement "textarea")
        gone!    (editor-elements/register! (editor-elements/editor-id note) textarea)]
    (.appendChild js/document.body textarea)
    (set! (.-value textarea) text)
    (try
      (f textarea)
      (finally
        (gone!)
        (.remove textarea)))))


(defn- told
  []
  (mapv #(.-title %) (:told @world)))


(use-fixtures :each
  {:before (fn []
             (reset! before-test @db/dsdb)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (edit-graph! (atomic-ops/make-page-new-op "Notes"))
             (edit-graph! (atomic-ops/make-block-new-op note {:page/title "Notes" :relation :last})))
   :after  #(d/reset-conn! db/dsdb @before-test)})


(deftest looking-for-pages
  (run-test-sync
    (outside!)
    (testing "asks the server with the new text only, and shows nothing yet"
      (link-offers/look-for! note 7 said)
      (is (= [[:post "/mentions" {:text said}]] (map (juxt :method :path :body) (:asked @world))))
      (is (nil? (link-offers/current))))
    (testing "gives what the server finds, in its order, with the place in the block"
      (answer! (mention "Home server" "box" false) (mention "Backup" "Backup" true))
      (is (= {:uid note :offers [{:title "Home server" :said "box" :at 11 :new false :picked false}
                                 {:title "Backup" :said "Backup" :at 27 :new false :picked true}]}
             (link-offers/current))))
    (testing "drops the offers for an earlier text, and an answer about it"
      (let [[earlier] (:asked @world)]
        (link-offers/look-for! note 0 "Milk")
        (is (nil? (link-offers/current)))
        (rf/dispatch (conj (:on-success earlier) {:mentions [(mention "Backup" "Backup" true)]}))
        (is (nil? (link-offers/current)))))
    (testing "shows nothing when there is no page, or only the page that the block is on"
      (answer!)
      (is (nil? (link-offers/current)))
      (link-offers/look-for! note 7 said)
      (answer! (mention "Notes" "box" true))
      (is (nil? (link-offers/current)))
      (is (= [] (told))))
    (testing "does not ask about an empty text, or one that is too long for the server"
      (reset! world {:asked [] :told []})
      (link-offers/look-for! note 0 " ")
      (link-offers/look-for! note 0 (str/join (repeat 20001 "a")))
      (is (= [] (:asked @world))))
    (testing "leaves the rest of the app state and the text alone"
      (is (= {:something "else"} @rf-db/app-db))
      (is (= in-block (saved))))))


(defn- suggest!
  "The server, asked for new pages last, answers with these words as their titles."
  [& words]
  (rf/dispatch (conj (:on-success (peek (:asked @world)))
                     {:pages (mapv #(dissoc (mention % % true) :sure) words)})))


(defn- offered
  []
  (mapv (juxt :title :new :picked) (:offers (link-offers/current))))


(deftest new-pages
  (let [look!  (fn []
                 (outside!)
                 (swap! rf-db/app-db session/signed-in {:page-suggestions-enabled true})
                 (link-offers/look-for! note 7 said))
        answer (fn [& mentions]
                 (rf/dispatch (conj (:on-success (first (:asked @world))) {:mentions (vec mentions)})))]
    (testing "are asked for beside the pages that are there, when the server can find them"
      (run-test-sync
        (look!)
        (is (= [["/mentions" {:text said}] ["/suggested-pages" {:text said}]] (map (juxt :path :body) (:asked @world))))))
    (testing "join the others below them, and are not picked"
      (run-test-sync
        (look!)
        (answer (mention "Backup" "Backup" true))
        (is (= [["Backup" false true]] (offered)))
        (suggest! "hot" "failed")
        (is (= [["Backup" false true] ["hot" true false] ["failed" true false]] (offered)))))
    (testing "come alone when no page is there, and also before the others"
      (run-test-sync
        (look!)
        (suggest! "hot")
        (is (= [["hot" true false]] (offered)))
        (answer (mention "Backup" "Backup" true))
        (is (= [["Backup" false true] ["hot" true false]] (offered)))))
    (testing "are not offered on the words of a page that is there, whichever comes first"
      (doseq [answers [[#(suggest! "box is" "hot") #(answer (mention "Home server" "box" false))]
                       [#(answer (mention "Home server" "box" false)) #(suggest! "box is" "hot")]]]
        (run-test-sync
          (look!)
          (run! #(%) answers)
          (is (= [["Home server" false false] ["hot" true false]] (offered))))))
    (testing "still come after the others were linked, but not on the same words"
      (run-test-sync
        (look!)
        (answer (mention "Backup" "Backup" true))
        (link-offers/link!)
        (is (nil? (link-offers/current)))
        (suggest! "Backup" "box")
        (is (= [["box" true false]] (offered)))
        (link-offers/pick! "box" true)
        (link-offers/link!)
        (is (= "Today: The [[box]] is hot, and [[Backup]] failed." (saved)))
        (is (= (session/signed-in {:something "else"} {:page-suggestions-enabled true}) @rf-db/app-db))))
    (testing "do not come after the offers were closed"
      (run-test-sync
        (look!)
        (answer (mention "Backup" "Backup" true))
        (link-offers/close!)
        (suggest! "box")
        (is (nil? (link-offers/current)))))
    (testing "leave nothing when neither question finds a page"
      (run-test-sync
        (look!)
        (answer)
        (suggest!)
        (is (= [] (told)))
        (is (= (session/signed-in {:something "else"} {:page-suggestions-enabled true}) @rf-db/app-db))))))


(deftest what-could-not-be-looked-for
  (let [look! (fn []
                (outside!)
                (swap! rf-db/app-db session/signed-in {:page-suggestions-enabled true})
                (link-offers/look-for! note 7 said))
        fail! (fn [asked problem] (rf/dispatch (conj (:on-failure asked) problem)))
        down  {:status 503 :body {:detail "The language model did not answer."}}
        press (fn [] (.onClick (.-action (peek (:told @world)))))]
    (testing "is told with the reason, beside the offers that came"
      (run-test-sync
        (look!)
        (let [[mentions pages] (:asked @world)]
          (rf/dispatch (conj (:on-success mentions) {:mentions [(mention "Backup" "Backup" true)]}))
          (fail! pages down)
          (is (= [["Backup" false true]] (offered)))
          (is (= ["Couldn't look for new pages"] (told)))
          (is (= "The language model did not answer." (.-description (peek (:told @world))))))))
    (testing "is told once when both fail, whatever the server answers"
      (doseq [problem [down {:status 0 :body nil} {:status 500 :body nil}]]
        (run-test-sync
          (look!)
          (run! #(fail! % problem) (:asked @world))
          (is (nil? (link-offers/current)))
          (is (= ["Couldn't look for pages to link"] (told))))))
    (testing "can be tried again, which asks only for what failed and keeps the offers"
      (run-test-sync
        (look!)
        (let [[mentions pages] (:asked @world)]
          (fail! pages down)
          (rf/dispatch (conj (:on-success mentions) {:mentions [(mention "Backup" "Backup" true)]}))
          (press)
          (is (= ["/mentions" "/suggested-pages" "/suggested-pages"] (map :path (:asked @world))))
          (press)
          (is (= 3 (count (:asked @world))) "not twice at once")
          (suggest! "hot")
          (is (= [["Backup" false true] ["hot" true false]] (offered)))
          (is (= 1 (count (told)))))))
    (testing "is not told after the offers were closed or a later text came, and is not tried again then"
      (run-test-sync
        (look!)
        (let [[_ pages] (:asked @world)]
          (link-offers/close!)
          (fail! pages down)
          (is (= [] (told)))
          (link-offers/look-for! note 7 said)
          (fail! pages down)
          (is (= [] (told)))
          (run! #(fail! % down) (drop 2 (:asked @world)))
          (link-offers/close!)
          (press)
          (is (= 4 (count (:asked @world)))))))))


(deftest picking
  (run-test-sync
    (outside!)
    (offer!)
    (let [seen (atom [])
          view (r/track! #(swap! seen conj (mapv :picked (:offers (link-offers/current)))))]
      (testing "changes that page only, and the view follows"
        (link-offers/pick! "Home server" true)
        (r/flush)
        (link-offers/pick! "Backup" false)
        (r/flush)
        (is (= [[false true] [true true] [true false]] @seen)))
      (testing "changes nothing for a page that is not offered"
        (link-offers/pick! "Milk" true)
        (is (= [true false] (mapv :picked (:offers (link-offers/current))))))
      (r/dispose! view))))


(deftest linking
  (testing "makes links that show the words, in a saved block"
    (run-test-sync
      (outside!)
      (offer!)
      (link-offers/pick! "Home server" true)
      (link-offers/link!)
      (is (= linked (saved)))
      (is (nil? (link-offers/current)))
      (is (= ["2 links added"] (told)))
      (testing "and the message can undo them, also after more was written"
        (save! (str linked " More."))
        (.onClick (.-action (first (:told @world))))
        (is (= (str in-block " More.") (saved))))
      (testing "and says so when they are not there any more"
        (.onClick (.-action (first (:told @world))))
        (is (= "The links are not there any more" (peek (told)))))))

  (testing "makes them in the editor when there is one, and the caret stays with its words"
    (run-test-sync
      (outside!)
      (offer!)
      (link-offers/pick! "Home server" true)
      (with-editor (str in-block " Not saved")
        (fn [textarea]
          (.setSelectionRange textarea (+ (count in-block) 4) (+ (count in-block) 4))
          (link-offers/link!)
          (is (= (str linked " Not saved") (.-value textarea)))
          (is (= (+ (count linked) 4) (.-selectionStart textarea) (.-selectionEnd textarea)))
          (is (= in-block (saved)))))))

  (testing "links the picked words only"
    (run-test-sync
      (outside!)
      (offer!)
      (link-offers/link!)
      (is (= "Today: The box is hot, and [[Backup]] failed." (saved)))
      (is (= ["Link added"] (told)))))

  (testing "finds the words when the text before them has changed, the closest of several"
    (run-test-sync
      (outside!)
      (offer!)
      (save! (str "Backup! And " in-block))
      (link-offers/link!)
      (is (= "Backup! And Today: The box is hot, and [[Backup]] failed." (saved)))))

  (testing "leaves alone what is gone or is in a link already"
    (run-test-sync
      (outside!)
      (offer!)
      (save! "See [[Backup]] and `Backup`")
      (link-offers/link!)
      (is (= "See [[Backup]] and `Backup`" (saved)))
      (is (= ["Nothing linked: the text has changed"] (told)))))

  (testing "changes nothing when none are picked"
    (run-test-sync
      (outside!)
      (offer!)
      (link-offers/pick! "Backup" false)
      (link-offers/link!)
      (is (= in-block (saved)))
      (is (= 2 (count (:offers (link-offers/current))))))))


(deftest closing
  (run-test-sync
    (outside!)
    (offer!)
    (link-offers/close!)
    (testing "drops the offers and leaves the text and the rest of the app state alone"
      (is (nil? (link-offers/current)))
      (is (= in-block (saved)))
      (is (= {:something "else"} @rf-db/app-db)))))


(deftest a-press-in-the-card
  (let [card   (js/document.createElement "div")
        button (js/document.createElement "button")]
    (.appendChild card button)
    (testing "is told from one elsewhere"
      (is (false? (link-offers/in-card? button)))
      (set! (.-className card) "link-offers")
      (is (true? (link-offers/in-card? button))))))
