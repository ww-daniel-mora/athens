(ns athens.features.right-sidebar.core-test
  "What the right sidebar promises. Uses only its public functions."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.graph.core           :as graph]
    [athens.features.right-sidebar.core   :as sidebar]
    [athens.features.session.core         :as session]
    [athens.lib.undo.core                 :as undo]
    [athens.self-hosted.presence.events]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]))


(def ^:private saved-graph (atom nil))
(def ^:private sent (atom []))


(defn- edit-graph!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(use-fixtures :each
  {:before (fn []
             (reset! saved-graph @db/dsdb)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (graph/follow!)
             (doseq [op [(atomic-ops/make-page-new-op "Red")
                         (atomic-ops/make-page-new-op "Blue")
                         (atomic-ops/make-block-new-op "green" {:page/title "Red" :relation :first})]]
               (edit-graph! op)))
   :after  (fn []
             (graph/pause!)
             (d/reset-conn! db/dsdb @saved-graph))})


(defn- changes-nothing?
  "Whether the graph is the same after `command!`."
  [command!]
  (let [before @db/dsdb]
    (command!)
    (= before @db/dsdb)))


(defn- with-sidebar
  "Runs `check` for a signed-in user whose sidebar has never been used."
  [check]
  (run-test-sync
    ;; The one thing outside the browser: sending the edit to the server.
    (reset! sent [])
    (rf/reg-fx :athens.features.sync.impl.effects/send! #(swap! sent conj %))
    (reset! rf-db/app-db
            (-> {:remote/rollback-tx-data {}}
                (session/account-changed {:user/uid "ada" :user/display-name "Ada"})
                (undo/reset)))
    (check)))


(defn- shown
  []
  (map :shows (sidebar/items)))


(defn- id-of
  [shows]
  (:id (first (filter #(= shows (:shows %)) (sidebar/items)))))


(deftest a-new-sidebar
  (with-sidebar
    (fn []
      (testing "is closed and empty"
        (is (false? (sidebar/open?)))
        (is (empty? (sidebar/items)))
        (is (false? (sidebar/loading?)) "and that is all, when the browser has the whole graph"))
      (testing "is 32 percent wide"
        (is (= 32 (sidebar/width)))))))


(deftest opening-an-item
  (with-sidebar
    (fn []
      (testing "opens the sidebar"
        (sidebar/open-item! [:page "Red"])
        (is (true? (sidebar/open?))))
      (testing "shows the item expanded, with an id"
        (is (= [{:shows [:page "Red"] :expanded? true}]
               (map #(dissoc % :id) (sidebar/items))))
        (is (string? (:id (first (sidebar/items))))))
      (testing "puts the newest on top"
        (sidebar/open-item! [:block "green"])
        (sidebar/open-item! [:graph "Blue"])
        (is (= [[:graph "Blue"] [:block "green"] [:page "Red"]] (shown))))
      (testing "adds a second item for the same thing"
        (sidebar/open-item! [:page "Red"])
        (is (= [[:page "Red"] [:graph "Blue"] [:block "green"] [:page "Red"]] (shown)))
        (is (= 4 (count (distinct (map :id (sidebar/items)))))))
      (testing "opens a closed sidebar, with the items it had"
        (sidebar/toggle!)
        (sidebar/open-item! [:page "Blue"])
        (is (true? (sidebar/open?)))
        (is (= 5 (count (sidebar/items)))))
      (testing "counts also what it cannot show"
        (sidebar/open-item! [:page "No such page"])
        (is (= [5 6] [(count (sidebar/items)) (sidebar/saved-count)]))))))


(deftest opening-what-is-not-there-yet
  (with-sidebar
    (fn []
      (testing "lists it once it is"
        (sidebar/open-item! [:page "Yellow"])
        (is (true? (sidebar/open?)))
        (is (= [] (shown)))
        (edit-graph! (atomic-ops/make-page-new-op "Yellow"))
        (is (= [[:page "Yellow"]] (shown)))))))


(deftest opening-from-an-event
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (sidebar/toggle!)
      (testing "does what open-item! does"
        (rf/dispatch (sidebar/open-item [:page "Blue"]))
        (is (true? (sidebar/open?)))
        (is (= [[:page "Blue"] [:page "Red"]] (shown)))))))


(deftest scrolling
  (with-sidebar
    (fn []
      (let [pane  (js/document.createElement "div")
            child (js/document.createElement "div")]
        (set! (.-className pane) "right-sidebar-content")
        (set! (.. pane -style -cssText) "height: 10px; overflow: auto")
        (set! (.. child -style -height) "100px")
        (.appendChild pane child)
        (.appendChild js/document.body pane)
        (set! (.-scrollTop pane) 50)
        (testing "goes back to the top when something is opened"
          (sidebar/open-item! [:page "Red"])
          (is (zero? (.-scrollTop pane))))
        (.remove pane)))))


(deftest asking-what-it-shows
  (with-sidebar
    (fn []
      (sidebar/open-item! [:graph "Red"])
      (testing "tells a page from the graph of that page"
        (is (true? (sidebar/shows? [:graph "Red"])))
        (is (false? (sidebar/shows? [:page "Red"])))
        (is (false? (sidebar/shows? [:graph "Blue"])))))))


(deftest asking-whether-an-element-is-inside
  (let [sidebar (js/document.createElement "div")
        child   (js/document.createElement "span")
        other   (js/document.createElement "div")]
    (set! (.-id sidebar) "right-sidebar")
    (set! (.-className other) "right-sidebar-content")
    (.appendChild sidebar child)
    (testing "says yes for the sidebar and what is in it"
      (is (true? (sidebar/inside? sidebar)))
      (is (true? (sidebar/inside? child))))
    (testing "says no for anything else, and for nil"
      (is (false? (sidebar/inside? other)))
      (is (false? (sidebar/inside? nil))))))


(deftest another-user
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (testing "has a sidebar of their own"
        (swap! rf-db/app-db #(session/account-changed % (assoc (session/me %) :user/display-name "Bob")))
        (rf/clear-subscription-cache!)
        (is (false? (sidebar/open?)))
        (is (= [] (shown)))))))


(deftest the-connection
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (testing "does not change whose sidebar it is"
        (swap! rf-db/app-db assoc :presence {:session-id "s" :users {"s" {:session-id "s" :username "Ada"}}})
        (is (= [[:page "Red"]] (shown)))
        (rf/dispatch [:presence/clear])
        (is (= [[:page "Red"]] (shown)))
        (sidebar/open-item! [:page "Blue"])
        (is (= [[:page "Blue"] [:page "Red"]] (shown)))
        (is (nil? (d/entity @db/dsdb [:node/title "@"]))))
      (testing "does not change who made an edit"
        (is (= #{"ada"} (into #{} (map :event/user-uid) @sent)))
        (is (= #{["ada"]} (d/q '[:find ?user :where [_ :event/user ?user]] @db/dsdb)))))))


(deftest removing-an-item
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (sidebar/open-item! [:page "Blue"])
      (testing "leaves the others, and the sidebar open"
        (sidebar/remove-item! (id-of [:page "Red"]))
        (is (= [[:page "Blue"]] (shown)))
        (is (true? (sidebar/open?))))
      (testing "closes the sidebar when it was the last"
        (sidebar/remove-item! (id-of [:page "Blue"]))
        (is (false? (sidebar/open?)))))))


(deftest removing-a-page
  (with-sidebar
    (fn []
      (doseq [item [[:page "Red"] [:graph "Red"] [:page "Red"] [:page "Blue"]]]
        (sidebar/open-item! item))
      (testing "takes out the page and its graph, and nothing else"
        (sidebar/remove-page! "Red")
        (is (= [[:page "Blue"]] (shown)))
        (is (true? (sidebar/open?))))
      (testing "closes the sidebar when nothing listed is left"
        (sidebar/remove-page! "Blue")
        (is (false? (sidebar/open?)))))))


(deftest an-item-whose-page-is-gone
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Blue"])
      (sidebar/open-item! [:page "Red"])
      (testing "is not listed"
        (edit-graph! (atomic-ops/make-page-remove-op "Blue"))
        (is (= [[:page "Red"]] (shown)))))))


(defn- following
  "Every answer a view gets from `ask`, before and after `change!`."
  [ask change!]
  (let [answers (atom [])
        view    (r/track! #(swap! answers conj (ask)))]
    (change!)
    (r/flush)
    (r/dispose! view)
    @answers))


(defn- view-answers
  []
  {:shown  (shown)
   :block? (sidebar/shows? [:block "green"])
   :page?  (sidebar/shows? [:page "Blue"])})


(deftest a-view-of-the-sidebar
  (with-sidebar
    (fn []
      (sidebar/open-item! [:block "green"])
      (sidebar/open-item! [:page "Blue"])
      (testing "drops an item when its block is deleted"
        (is (= [{:shown [[:page "Blue"] [:block "green"]] :block? true :page? true}
                {:shown [[:page "Blue"]] :block? false :page? true}]
               (following view-answers #(edit-graph! (atomic-ops/make-block-remove-op "green"))))))
      (testing "drops an item when its page is deleted"
        (is (= [{:shown [[:page "Blue"]] :block? false :page? true}
                {:shown [] :block? false :page? false}]
               (following view-answers #(edit-graph! (atomic-ops/make-page-remove-op "Blue"))))))
      (testing "lists an item again when its page is back"
        (is (= [{:shown [] :block? false :page? false}
                {:shown [[:page "Blue"]] :block? false :page? true}]
               (following view-answers #(edit-graph! (atomic-ops/make-page-new-op "Blue")))))))))


(deftest every-item-includes-those-not-listed
  (with-sidebar
    (fn []
      (doseq [item [[:page "Blue"] [:graph "Blue"] [:block "green"] [:page "Red"]]]
        (sidebar/open-item! item))
      (edit-graph! (atomic-ops/make-page-remove-op "Blue"))
      (testing "when taking out a page"
        (sidebar/remove-page! "Blue")
        (edit-graph! (atomic-ops/make-page-new-op "Blue"))
        (is (= [[:page "Red"] [:block "green"]] (shown))))
      (testing "when replacing"
        (edit-graph! (atomic-ops/make-block-remove-op "green"))
        (sidebar/replace-item! [:block "green"] [:page "Blue"])
        (is (= [[:page "Red"] [:page "Blue"]] (shown))))
      (testing "when clearing"
        (edit-graph! (atomic-ops/make-page-remove-op "Blue"))
        (sidebar/clear!)
        (edit-graph! (atomic-ops/make-page-new-op "Blue"))
        (is (empty? (shown)))))))


(deftest a-kind-that-is-not-known
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (testing "is not opened"
        (is (changes-nothing? #(sidebar/open-item! [:widget "Red"])))
        (sidebar/toggle!)
        (is (changes-nothing? #(rf/dispatch (sidebar/open-item [:widget "Red"])))))
      (testing "replaces nothing"
        (is (changes-nothing? #(sidebar/replace-item! [:page "Red"] [:widget "Red"]))))
      (testing "is not listed when the graph already holds it"
        (sidebar/open-item! [:page "Blue"])
        ;; As saved in a person's graph.
        (let [[uid ops] (graph-ops/build-path @db/dsdb [:block/uid (id-of [:page "Blue"])]
                                              ["athens/right-sidebar/items/type"])]
          (run! edit-graph! (conj (vec ops) (graph-ops/build-block-save-op @db/dsdb uid "widget"))))
        (is (= [[:page "Red"]] (shown)))))))


(deftest an-id-that-is-not-an-item
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (sidebar/open-item! [:page "Blue"])
      (let [red  (id-of [:page "Red"])
            gone (id-of [:page "Blue"])]
        (sidebar/remove-item! gone)
        (doseq [id [gone "green" "f00dfacade"]]
          (testing "removes nothing"
            (is (changes-nothing? #(sidebar/remove-item! id))))
          (testing "toggles nothing"
            (is (changes-nothing? #(sidebar/toggle-item! id))))
          (testing "moves nothing"
            (is (changes-nothing? #(sidebar/move-item! id :before red)))
            (is (changes-nothing? #(sidebar/move-item! red :after id)))))))))


(deftest moving-to-no-place
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (sidebar/open-item! [:page "Blue"])
      (testing "changes nothing unless it is :before or :after another item"
        (is (changes-nothing? #(sidebar/move-item! (id-of [:page "Red"]) :first (id-of [:page "Blue"]))))
        (is (changes-nothing? #(sidebar/move-item! (id-of [:page "Red"]) :before (id-of [:page "Red"]))))))))


(deftest replacing-an-item
  (with-sidebar
    (fn []
      (doseq [item [[:block "green"] [:page "Blue"] [:block "green"]]]
        (sidebar/open-item! item))
      (sidebar/toggle-item! (:id (last (sidebar/items))))
      (let [before (sidebar/items)]
        (testing "changes every item that shows it, and no other"
          (sidebar/replace-item! [:block "green"] [:page "Red"])
          (is (= [[:page "Red"] [:page "Blue"] [:page "Red"]] (shown))))
        (testing "keeps each id, place and whether it is expanded"
          (is (= (map (juxt :id :expanded?) before)
                 (map (juxt :id :expanded?) (sidebar/items)))))))))


(deftest moving-an-item
  (with-sidebar
    (fn []
      (doseq [title ["Red" "Blue" "Green" "Teal"]]
        (edit-graph! (atomic-ops/make-page-new-op (str title " page")))
        (sidebar/open-item! [:page (str title " page")]))
      (let [move! (fn [title where other]
                    (sidebar/move-item! (id-of [:page (str title " page")])
                                        where
                                        (id-of [:page (str other " page")])))
            order #(map (fn [[_ title]] (first (.split title " "))) (shown))]
        (testing "puts it before another"
          (move! "Red" :before "Green")
          (is (= ["Teal" "Red" "Green" "Blue"] (order))))
        (testing "puts it after another"
          (move! "Teal" :after "Green")
          (is (= ["Red" "Green" "Teal" "Blue"] (order))))))))


(deftest toggling-an-item
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (sidebar/open-item! [:page "Blue"])
      (testing "collapses it and no other, then expands it"
        (sidebar/toggle-item! (id-of [:page "Red"]))
        (is (= [true false] (map :expanded? (sidebar/items))))
        (sidebar/toggle-item! (id-of [:page "Red"]))
        (is (= [true true] (map :expanded? (sidebar/items))))))))


(deftest toggling-the-sidebar
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (testing "closes it, then opens it with the same items"
        (let [before (sidebar/items)]
          (sidebar/toggle!)
          (is (false? (sidebar/open?)))
          (is (= before (sidebar/items)))
          (sidebar/toggle!)
          (is (true? (sidebar/open?)))
          (is (= before (sidebar/items))))))))


(deftest clearing
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (sidebar/set-width! 45.5)
      (testing "closes the sidebar and takes out everything"
        (sidebar/clear!)
        (is (false? (sidebar/open?)))
        (is (= [] (shown))))
      (testing "keeps the width"
        (is (= 45.5 (sidebar/width))))
      (testing "takes out the items of a closed sidebar too"
        (sidebar/open-item! [:page "Red"])
        (sidebar/toggle!)
        (sidebar/clear!)
        (is (false? (sidebar/open?)))
        (is (= [] (shown)))))))


(deftest a-closed-sidebar
  (with-sidebar
    (fn []
      (doseq [item [[:page "Red"] [:page "Blue"] [:block "green"]]]
        (sidebar/open-item! item))
      (sidebar/toggle!)
      (testing "stays closed under every other command"
        (doseq [command! [#(sidebar/toggle-item! (id-of [:page "Red"]))
                          #(sidebar/move-item! (id-of [:page "Red"]) :before (id-of [:block "green"]))
                          #(sidebar/replace-item! [:page "Red"] [:graph "Red"])
                          #(sidebar/set-width! 45.5)
                          #(sidebar/remove-item! (id-of [:block "green"]))
                          #(sidebar/remove-page! "Red")
                          #(sidebar/remove-page! "Blue")
                          #(sidebar/clear!)]]
          (command!)
          (is (false? (sidebar/open?))))))))


(deftest the-width
  (with-sidebar
    (fn []
      (sidebar/open-item! [:page "Red"])
      (testing "is what was last set, and nothing else changes"
        (let [before (sidebar/items)]
          (sidebar/set-width! 45.5)
          (sidebar/set-width! 27)
          (is (= 27 (sidebar/width)))
          (is (= before (sidebar/items)))
          (is (true? (sidebar/open?)))))
      (testing "is 32 when the saved value is not a number"
        ;; As saved in a person's graph.
        (let [[uid ops] (graph-ops/build-path @db/dsdb [:node/title "@Ada"] ["athens/right-sidebar/width"])]
          (run! edit-graph! (conj (vec ops) (graph-ops/build-block-save-op @db/dsdb uid "27px"))))
        (is (= 32 (sidebar/width)))))))


(defn- everything
  []
  {:open? (sidebar/open?)
   :items (sidebar/items)
   :width (sidebar/width)})


(def ^:private commands
  "Every command, by the name it is logged under, on the sidebar that
  `every-command` sets up."
  [[:right-sidebar/open-item #(sidebar/open-item! [:page "Blue"])]
   [:right-sidebar/remove-item #(sidebar/remove-item! (id-of [:block "green"]))]
   [:right-sidebar/remove-page #(sidebar/remove-page! "Red")]
   [:right-sidebar/replace-item #(sidebar/replace-item! [:page "Red"] [:graph "Blue"])]
   [:right-sidebar/move-item #(sidebar/move-item! (id-of [:block "green"]) :after (:id (last (sidebar/items))))]
   [:right-sidebar/toggle-item #(sidebar/toggle-item! (id-of [:block "green"]))]
   [:right-sidebar/toggle #(sidebar/toggle!)]
   [:right-sidebar/clear #(sidebar/clear!)]
   [:right-sidebar/set-width #(sidebar/set-width! 45.5)]])


(defn- undone?
  "Whether `command!` changes the sidebar and one undo puts it all back."
  [command!]
  (let [before (everything)
        _      (command!)
        after  (everything)]
    (rf/dispatch [:undo])
    (and (not= before after)
         (= before (everything)))))


(deftest every-command
  (with-sidebar
    (fn []
      (doseq [item [[:page "Red"] [:block "green"] [:page "Red"]]]
        (sidebar/open-item! item))
      (testing "is one step to undo"
        (doseq [[logged-as command!] commands]
          (is (undone? command!) (str logged-as))))
      (testing "is one step to undo when it takes out the last item and closes"
        (sidebar/remove-item! (id-of [:block "green"]))
        (is (undone? #(sidebar/remove-page! "Red")))
        (sidebar/remove-page! "Red")
        (sidebar/open-item! [:block "green"])
        (is (undone? #(sidebar/remove-item! (id-of [:block "green"])))))
      (testing "is saved in the event log under its own name"
        (doseq [[logged-as command!] commands]
          (sidebar/clear!)
          (doseq [item [[:page "Red"] [:block "green"] [:page "Red"]]]
            (sidebar/open-item! item))
          (reset! sent [])
          (command!)
          (is (= [logged-as] (map #(-> % :event/op :op/trigger :op/type) @sent))))))))
