(ns athens.features.pages.core-test
  "What the pages promise. Uses only the public functions and the events of `core`.
  `impl/choice_test` has which component `view` and `panel` choose, and `test/e2e` holds
  what those draw: `all-pages`, `daily-note`, `graph`, `navigation-bar`, `page-new` and
  `right-sidebar`."
  (:require
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/theme/theme"                       :refer [theme]]
    ["@chakra-ui/react"                   :refer [ChakraProvider]]
    ["react-dom"                          :refer [flushSync]]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.graph.core           :as graph]
    [athens.features.pages.core           :as pages]
    [athens.features.records.core         :as records]
    [athens.features.right-sidebar.core   :as sidebar]
    [athens.features.session.core         :as session]
    [athens.lib.dates.core                :as dates]
    [athens.lib.undo.core                 :as undo]
    [athens.screen                        :as screen]
    [athens.self-hosted.presence.events]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]
    [reagent.dom.client                   :as rdom]))


(def ^:private saved-graph (atom nil))
(def ^:private saved-app (atom nil))
(def ^:private went (atom []))


(use-fixtures :each
  {:before (fn []
             (reset! saved-graph @db/dsdb)
             (reset! saved-app @rf-db/app-db)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (graph/follow!)
             (atomic-resolver/resolve-transact!
               db/dsdb (common-events/build-atomic-event (atomic-ops/make-page-new-op "Red"))))
   :after  (fn []
             (graph/pause!)
             (d/reset-conn! db/dsdb @saved-graph)
             (reset! rf-db/app-db @saved-app))})


(rf/reg-event-fx
  ::twice
  (fn [_ [_ event]]
    {:dispatch-n [event event]}))


(defn- signed-in
  [check]
  (run-test-sync
    ;; Outside the browser: sending edits to the server and changing the address.
    (rf/reg-fx :athens.features.sync.impl.effects/send! identity)
    (rf/reg-fx :navigate! #(swap! went conj (vec %)))
    (reset! went [])
    (reset! rf-db/app-db
            (-> {:remote/rollback-tx-data {}
                 :something/else          7}
                (session/account-changed {:user/uid "ada" :user/display-name "Ada"})
                (undo/reset)))
    (check)))


(defn- uid-of
  [title]
  (common-db/get-page-uid @db/dsdb title))


(defn- blocks-of
  [title]
  (:block/children (common-db/get-block-document @db/dsdb [:node/title title])))


(defn- editing
  []
  (:editing/uid @rf-db/app-db))


(deftest making-a-page
  (signed-in
    (fn []
      (testing "makes it with one block, and opens it"
        (pages/create! "Blue" false)
        (is (= 1 (count (blocks-of "Blue"))))
        (is (= [[:page {:id (uid-of "Blue")}]] @went))
        (is (false? (sidebar/open?))))
      (testing "opens a page that has the title, and adds nothing to it"
        (reset! went [])
        (let [uid (uid-of "Red")]
          (pages/create! "Red" false)
          (is (= uid (uid-of "Red")))
          (is (empty? (blocks-of "Red")))
          (is (= [[:page {:id uid}]] @went))))
      (testing "beside the page, opens it there only"
        (reset! went [])
        (pages/create! "Green" true)
        (is (= [[:page "Green"]] (map :shows (sidebar/items))))
        (is (= [] @went)))
      (testing "makes the page of a day, and opens it"
        (reset! went [])
        (pages/create! "January 02, 2026" false)
        (is (= [[:page {:id "01-02-2026"}]] @went))
        (pages/create! "January 03, 2026" true)
        (is (= [:page "January 03, 2026"] (:shows (first (sidebar/items)))))))))


(deftest making-a-day
  (signed-in
    (fn []
      (let [day (dates/get-day (dates/uid-to-date "01-05-2026") 0)]
        (testing "twice makes one page with one block"
          (rf/dispatch [::twice [:daily-note/ensure-day day]])
          (is (= (:uid day) (uid-of (:title day))))
          (is (= 1 (count (blocks-of (:title day))))))
        (testing "does not open it"
          (is (= [] @went)))
        (testing "leaves a day that is there"
          (rf/dispatch [:daily-note/ensure-day day])
          (is (= 1 (count (blocks-of (:title day))))))))))


(defn- not-loaded!
  "Makes the graph of the app a part of one, with a page of this title whose block is
  not here. Returns what the server is asked for."
  [title]
  (let [server (reduce (fn [db op] (:db (atomic-resolver/apply-event db (common-events/build-atomic-event op))))
                       common-db/empty-db
                       [(atomic-ops/make-page-new-op title)
                        (atomic-ops/make-block-new-op "there0001" {:page/title title :relation :first})])
        told   (records/pages server)
        asked  (atom [])]
    (d/reset-conn! db/dsdb (records/graph told))
    (graph/forget!)
    (graph/told! @db/dsdb {:put told} {:put told})
    (graph/on-missing! #(do (swap! asked conj %) true))
    asked))


(deftest a-page-that-is-only-not-loaded
  (signed-in
    (fn []
      (try
        (testing "is not made again as a day"
          (let [asked (not-loaded! "January 05, 2026")]
            (rf/dispatch [:daily-note/ensure-day (dates/get-day (dates/uid-to-date "01-05-2026") 0)])
            (pages/open-days! "01-05-2026")
            (is (empty? (blocks-of "January 05, 2026")))
            (is (= [] @asked))))
        (testing "is opened by `create!`, which adds nothing to it"
          (let [asked (not-loaded! "Blue")]
            (reset! went [])
            (pages/create! "Blue" false)
            (is (= [[:page {:id (uid-of "Blue")}]] @went))
            (is (empty? (blocks-of "Blue")))
            (is (= [] @asked))))
        (finally
          (graph/forget!)
          (graph/on-missing! (constantly false)))))))


(deftest opening-the-daily-notes
  (signed-in
    (fn []
      (let [feed #(:daily-notes/items @rf-db/app-db)]
        (testing "starts at the day, and goes there"
          (pages/open-days! "01-05-2026")
          (is (= ["01-05-2026"] (feed)))
          (is (= [[:home]] @went)))
        (testing "makes a missing day of the uid, once"
          (pages/open-days! "01-05-2026")
          (is (= 1 (count (blocks-of "January 05, 2026"))))
          (pages/open-days! "07-04-2999")
          (is (= 1 (count (blocks-of "July 04, 2999")))))
        (reset! went [])
        (pages/open-days! "01-05-2026")
        (testing "starts at today without a uid"
          (pages/open-days!)
          (is (= [] (feed)))
          (is (= [[:home] [:home]] @went)))
        (testing "starts at today with a uid that is not that of a day"
          (doseq [uid [nil "abc123def" "13-45-2026" "01-05-2026x" (uid-of "Red")]]
            (pages/open-days! "01-05-2026")
            (pages/open-days! uid)
            (is (= [] (feed)) uid)))
        (testing "leaves the rest of the app state"
          (is (= 7 (:something/else @rf-db/app-db))))))))


(deftest the-first-day
  (signed-in
    (fn []
      (let [seen  (atom [])
            watch (r/track! #(swap! seen conj (pages/first-day)))]
        (r/flush)
        (testing "is nil without a day"
          (is (nil? (pages/first-day {})))
          (is (nil? (pages/first-day {:daily-notes/items []})))
          (is (= [nil] @seen)))
        (testing "is the day at the top, which a view follows"
          (is (= "01-05-2026" (pages/first-day {:daily-notes/items ["01-05-2026" "01-04-2026"]})))
          (pages/open-days! "01-05-2026")
          (r/flush)
          (is (= "01-05-2026" (pages/first-day)))
          (swap! rf-db/app-db update :daily-notes/items conj "01-04-2026")
          (r/flush)
          (pages/open-days!)
          (r/flush)
          (is (= [nil "01-05-2026" nil] @seen)))
        (r/dispose! watch)))))


(defn- drawn
  "The text that `hiccup` draws, with what the app has around it."
  [hiccup]
  (let [el   (js/document.createElement "div")
        _    (js/document.body.appendChild el)
        root (rdom/create-root el)]
    (try
      (flushSync #(rdom/render root [:> ChakraProvider {:value theme}
                                     [:> ContextMenuProvider hiccup]]))
      (.-textContent el)
      (finally
        (rdom/unmount root)
        (.remove el)))))


(deftest drawing-a-page
  (signed-in
    (fn []
      (rf/dispatch [:page/new {:title "Blue" :block-uid "blue00001"}])
      (atomic-resolver/resolve-transact!
        db/dsdb (common-events/build-atomic-event (atomic-ops/make-block-save-op "blue00001" "a text of blue")))
      (swap! rf-db/app-db assoc :current-route {:data {:name :page} :path-params {:id (uid-of "Blue")}})
      (rf/clear-subscription-cache!)
      (testing "`view` draws the page of the current address"
        (is (re-find #"a text of blue" (drawn [pages/view]))))
      (testing "`panel` draws a page, or a block"
        (is (re-find #"a text of blue" (drawn (pages/panel :page (uid-of "Blue") "Blue"))))
        (is (re-find #"a text of blue" (drawn (pages/panel :block "blue00001" nil))))))))


(deftest the-menu-of-a-page
  (testing "`page-menu` draws the button that opens it"
    (let [seen (atom nil)]
      (drawn [:div {:ref #(when % (reset! seen %))} [pages/page-menu "Blue" false]])
      (is (some? (.querySelector @seen "button[aria-label='Page menu']"))))))


;; test/e2e/navigation-bar.spec.ts scrolls through the days.
(deftest the-title-out-of-sight
  (testing "`day-at-top` is nil on a page that is not of the daily notes"
    (is (nil? (pages/day-at-top))))
  (testing "`scroll-to-title!` scrolls the page to its start"
    (let [page (.createElement js/document "div")]
      (set! (.-className page) "main-content")
      (set! (.. page -style -cssText) "height: 100px; overflow: auto")
      (set! (.-innerHTML page) "<div style='height: 1000px'></div>")
      (.appendChild (.-body js/document) page)
      (set! (.-scrollTop page) 300)
      (pages/scroll-to-title!)
      (is (zero? (.-scrollTop page)))
      (.remove page))))


(deftest the-editor-on-a-touch-screen
  (with-redefs [screen/coarse-pointer? (constantly true)]
    (signed-in
      (fn []
        (testing "stays closed in a day that nobody asked for"
          (rf/dispatch [:daily-note/ensure-day (dates/get-day (dates/uid-to-date "01-05-2026") 0)])
          (is (nil? (editing))))
        (testing "opens in a page that someone makes"
          (pages/create! "Blue" false)
          (is (= (:block/uid (first (blocks-of "Blue"))) (editing))))))))


(defn- part-without-connection!
  "Makes the graph of the app a part of one with a page \"Old\", to which a block that is
  not here links. Nothing can be asked for."
  []
  (let [server (reduce (fn [db op] (:db (atomic-resolver/apply-event db (common-events/build-atomic-event op))))
                       common-db/empty-db
                       [(atomic-ops/make-page-new-op "Old")
                        (atomic-ops/make-page-new-op "Other")
                        (atomic-ops/make-block-new-op "link00001" {:page/title "Other" :relation :first})
                        (atomic-ops/make-block-save-op "link00001" "see [[Old]]")])
        told   (records/pages server)]
    (d/reset-conn! db/dsdb (records/graph told))
    (graph/forget!)
    (graph/told! @db/dsdb {:put told} {:put told})
    (graph/on-missing! (constantly false))))


(deftest renaming-a-page
  (signed-in
    (fn []
      (let [heard (atom [])
            names (fn [old new]
                    [:page/rename {:old-name old
                                   :new-name new
                                   :callback #(swap! heard conj :renamed)
                                   :gave-up  #(swap! heard conj :gave-up)}])
            toast util/toast]
        (testing "calls back afterwards"
          (let [uid (uid-of "Red")]
            (rf/dispatch (names "Red" "Rose"))
            (is (= uid (uid-of "Rose")))
            (is (= [:renamed] @heard))))
        (testing "calls gave-up, and renames nothing, when what it needs cannot be loaded"
          (reset! heard [])
          (try
            (set! util/toast (constantly nil))
            (part-without-connection!)
            (rf/dispatch (names "Old" "New"))
            (is (= [:gave-up] @heard))
            (is (some? (uid-of "Old")))
            (is (nil? (uid-of "New")))
            (finally
              (set! util/toast toast)
              (graph/forget!))))))))
