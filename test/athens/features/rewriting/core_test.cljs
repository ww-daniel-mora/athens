(ns athens.features.rewriting.core-test
  "What Clean up and Summarize promise. The server is played by this file."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.features.graph.core           :as graph]
    [athens.features.queries.core         :as queries]
    [athens.features.records.core         :as records]
    [athens.features.rewriting.core       :as rewriting]
    [athens.features.session.core         :as session]
    [athens.lib.editor-elements.core      :as editor-elements]
    [athens.lib.embeds.core               :as embeds]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]))


;; Uids like the app's own.
(def ^:private note "a1f3c9e20")
(def ^:private other "c05e8b6d4")


;; `:asked` is what the server was asked, `:told` what the user was told, and `:sent`
;; the events that changed the graph.
(def ^:private world (atom nil))
(def ^:private saved-graph (atom nil))


(defn- edit-graph!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(defn- save!
  [uid text]
  (edit-graph! (graph-ops/build-block-save-op @db/dsdb uid text)))


(defn- outline
  "The text of a block, and the texts under it."
  [uid]
  (let [{:block/keys [string children]} (common-db/pull @db/dsdb [:block/string {:block/children [:block/string :block/order]}] [:block/uid uid])]
    (into [string] (map :block/string (sort-by :block/order children)))))


(use-fixtures :each
  {:before (fn []
             (reset! saved-graph @db/dsdb)
             (reset! world {:asked [] :told [] :sent []})
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (edit-graph! (atomic-ops/make-page-new-op "Notes"))
             (doseq [[uid text] [[note "um call Ann"] [other "buy milk"]]]
               (edit-graph! (atomic-ops/make-block-new-op uid {:page/title "Notes" :relation :last}))
               (save! uid text))
             (edit-graph! (atomic-ops/make-block-new-op "d4e5f6a7b" {:block/uid note :relation :first}))
             (save! "d4e5f6a7b" "her number"))
   :after  #(d/reset-conn! db/dsdb @saved-graph)})


(defn- outside!
  "Stands in for the server and the messages. Call it inside `run-test-sync`, which
  takes this back."
  []
  (reset! rf-db/app-db {:something "else"})
  (rf/reg-fx :api #(swap! world update :asked conj %))
  (rf/reg-fx :toast #(swap! world update :told conj [(.-status %) (.-title %) (.-description %)]))
  (rf/reg-event-fx :resolve-transact-forward
                   (fn [_ [_ event]]
                     (swap! world update :sent conj event)
                     (atomic-resolver/resolve-transact! db/dsdb event)
                     nil)))


(defn- answer!
  ([kind answer] (answer! (peek (:asked @world)) kind answer))
  ([question kind answer] (rf/dispatch (conj (kind question) answer))))


(deftest whether-there-is-a-language-model
  (testing "is what the server said, and no before that"
    (is (= [true false false]
           (map rewriting/enabled? [(session/signed-in {} {:text-cleanup-enabled true})
                                    (session/signed-in {} {:text-cleanup-enabled false})
                                    {}]))))
  (testing "reaches a view when it changes"
    (run-test-sync
      (reset! rf-db/app-db {})
      (let [answers  (atom [])
            follower (r/track! #(swap! answers conj (rewriting/enabled?)))]
        (swap! rf-db/app-db session/signed-in {:text-cleanup-enabled true})
        (r/flush)
        (is (= [false true] @answers))
        (r/dispose! follower)))))


(deftest cleaning-up
  (run-test-sync
    (outside!)
    (rewriting/clean-up! note)
    (testing "sends the text of the block, and says that it is going on"
      (is (= [["/rewrites" :post {:kind "cleanUp" :text "um call Ann"}]]
             (map (juxt :path :method :body) (:asked @world))))
      (is (= [["loading" "Cleaning up" nil]] (:told @world))))
    (testing "does nothing for a block that is being written again"
      (rewriting/clean-up! note)
      (rewriting/summarize! note)
      (is (= 1 (count (:asked @world)))))
    (testing "changes the text in one step, and nothing else"
      (answer! :on-success {:text "Call Ann."})
      (is (= ["Call Ann." "her number"] (outline note)))
      (is (= ["buy milk"] (outline other)))
      (is (= 1 (count (:sent @world))))
      (is (= {:something "else"} @rf-db/app-db)))
    (testing "says so when there is nothing to change"
      (rewriting/clean-up! note)
      (answer! :on-success {:text "Call Ann."})
      (is (= ["success" "Nothing to change" nil] (peek (:told @world))))
      (is (= 1 (count (:sent @world))))
      (save! note "Call Ann. ")
      (rewriting/summarize! note)
      (answer! :on-success {:text "Call Ann."})
      (is (= ["Call Ann. " "her number"] (outline note))))
    (testing "works on the block itself for its uid in an embed"
      (rewriting/clean-up! (embeds/inside other "77"))
      (answer! :on-success {:text "Buy milk."})
      (is (= ["Buy milk."] (outline other))))))


(deftest summarizing
  (run-test-sync
    (outside!)
    (testing "puts the full text in a new first block under the summary, in one step"
      (rewriting/summarize! note)
      (is (= {:kind "summary" :text "um call Ann"} (:body (peek (:asked @world)))))
      (is (= [["loading" "Summarizing" nil]] (:told @world)))
      (answer! :on-success {:text "Ann."})
      (is (= ["Ann." "um call Ann" "her number"] (outline note)))
      (is (= 1 (count (:sent @world)))))))


(deftest several-blocks
  (run-test-sync
    (outside!)
    (testing "are written again side by side"
      (rewriting/clean-up! note)
      (rewriting/clean-up! other)
      (let [[first-question second-question] (:asked @world)]
        (answer! second-question :on-success {:text "Buy milk."})
        (answer! first-question :on-success {:text "Call Ann."}))
      (is (= [["Call Ann." "her number"] ["Buy milk."]] (map outline [note other]))))))


(deftest a-block-that-changed-meanwhile
  (run-test-sync
    (outside!)
    (testing "stays as it is, and a message says so"
      (rewriting/clean-up! note)
      (save! note "call Bob")
      (answer! :on-success {:text "Call Ann."})
      (is (= ["call Bob" "her number"] (outline note)))
      (is (= ["info" "The block changed meanwhile" "It stays as it is."] (peek (:told @world)))))
    (testing "also counts when the change is typed and not saved yet"
      (let [textarea (js/document.createElement "textarea")
            gone!    (editor-elements/register! (editor-elements/editor-id note) textarea)]
        (set! (.-value textarea) "call Bob")
        (rewriting/clean-up! note)
        (set! (.-value textarea) "call Bob now")
        (answer! :on-success {:text "Call Bob."})
        (gone!)
        (is (= ["call Bob" "her number"] (outline note)))))
    (testing "or when the block is gone"
      (rewriting/clean-up! other)
      (edit-graph! (atomic-ops/make-block-remove-op other))
      (answer! :on-success {:text "Buy milk."})
      (is (empty? (:sent @world))))))


(deftest no-new-text
  (run-test-sync
    (outside!)
    (testing "a message says why the server had none, and the block can be tried again"
      (rewriting/clean-up! note)
      (answer! :on-failure {:status 503 :body {:detail "Too busy."}})
      (is (= ["error" "The text stays as it is" "Too busy."] (peek (:told @world))))
      (rewriting/clean-up! note)
      (answer! :on-failure {:status 0 :body nil})
      (is (= "The server did not answer." (last (peek (:told @world)))))
      (is (= ["um call Ann" "her number"] (outline note)))
      (is (= {:something "else"} @rf-db/app-db)))
    (testing "a message says that a block without text, or one that is not saved, has nothing to write"
      (let [asked (count (:asked @world))]
        (save! note " ")
        (rewriting/clean-up! note)
        (rewriting/summarize! "f9e8d7c6b")
        (is (= ["This block has no text" "Finish this text first"] (map second (take-last 2 (:told @world)))))
        (is (= asked (count (:asked @world))))))))


(defn- soon
  []
  (js/Promise. #(js/setTimeout % 50)))


(deftest a-block-that-is-not-here-any-more-but-on-the-server
  (async done
         (let [server    @db/dsdb
               restore   (rf/make-restore-fn)
               state     @rf-db/app-db
               toast     util/toast
               questions (atom [])
               here!     (fn [change]
                           (d/transact! db/dsdb (records/tx @db/dsdb change))
                           (graph/told! @db/dsdb change change))
               leave!    (fn []
                           (d/reset-conn! db/dsdb (records/graph (records/pages server)))
                           (graph/forget!)
                           (graph/told! @db/dsdb {:put (records/pages server)} {:put (records/pages server)}))]
           (outside!)
           (set! util/toast (constantly nil))
           (rewriting/summarize! note)
           (-> (soon)
               (.then (fn []
                        (leave!)
                        (answer! :on-success {:text "Ann."})
                        (soon)))
               (.then (fn []
                        (is (= {:something "else"} @rf-db/app-db) "without a connection the work ends")
                        (is (empty? (:sent @world)))
                        (d/reset-conn! db/dsdb server)
                        (graph/forget!)
                        (rewriting/summarize! note)
                        (soon)))
               (.then (fn []
                        (leave!)
                        (graph/on-missing! #(do (swap! questions conj %) true))
                        (answer! :on-success {:text "Ann."})
                        (soon)))
               (.then (fn []
                        (is (not-any? #{"The block changed meanwhile"} (map second (:told @world)))
                            "nobody is told that the block changed")
                        (here! {:put (mapv #(records/of server %) [note "d4e5f6a7b"])})
                        (run! graph/answered! @questions)
                        (soon)))
               (.then #(is (= ["Ann." "um call Ann" "her number"] (outline note))
                           "it gets the summary once it is here"))
               (.catch #(is (nil? %)))
               (.finally (fn []
                           (graph/on-missing! (constantly false))
                           (graph/forget!)
                           (set! util/toast toast)
                           (restore)
                           (reset! rf-db/app-db state)
                           (done)))))))


(def menu-entry
  "What the entry that the library adds to the menu of a block draws."
  @#'rewriting/menu-entry)


(deftest what-rewriting-adds-to-the-menu-of-a-block
  (let [offered (fn [uid several?]
                  (->> (menu-entry {:uid uid :several? several?})
                       (tree-seq coll? seq)
                       (filter #(and (map? %) (:value %)))
                       (map :value)))]
    (with-redefs [rewriting/enabled? (fn
                                       ([] true)
                                       ([_] true))
                  queries/query?     #(= "ask000001" %)]
      (testing "cleans up and summarizes one block"
        (is (= ["clean-up" "summarize"] (offered "plain0001" false))))
      (testing "is nothing with several blocks selected, or for a query"
        (is (= [] (offered "plain0001" true)))
        (is (= [] (offered "ask000001" false)))))
    (with-redefs [rewriting/enabled? (fn
                                       ([] false)
                                       ([_] false))]
      (testing "is nothing without a language model"
        (is (= [] (offered "plain0001" false)))))))
