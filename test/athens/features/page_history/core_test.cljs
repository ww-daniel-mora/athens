(ns athens.features.page-history.core-test
  "What the history of a page promises. Uses only its public functions."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.page-history.core    :as page-history]
    [athens.features.session.core         :as session]
    [athens.lib.undo.core                 :as undo]
    [athens.lib.wire.core                 :as wire]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [clojure.string                       :as string]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved-graph (atom nil))
(def ^:private sent (atom []))
(def ^:private toasts (atom []))
(def ^:private requests (atom []))
(def ^:private frame (atom nil))


(use-fixtures :each
  {:before #(reset! saved-graph @db/dsdb)
   :after  #(d/reset-conn! db/dsdb @saved-graph)})


(defn- block
  [uid text & more]
  (merge {:uid uid :string text :open true :parent "plan"} (apply hash-map more)))


(def ^:private versions
  "The page before the first change, and after each."
  [nil
   {:title "Plan"}
   {:title "Plan" :blocks [(block "a" "Buy pain")]}
   {:title "Plan" :blocks [(block "a" "Buy paint")
                           (block "t" "" :parent "a" :property ":comment/threads")
                           (block "p" "blue" :parent "a" :property "colour")
                           (block "b" "Ask Sam")]}
   {:title "The plan" :blocks [(block "a" "Buy paint")]}])


(defn- change
  [n time user]
  {:seq n :time (.toISOString (js/Date. time)) :user user})


(defn- answer
  "What the server answers. The entries of the log are 10 times the number of the
  change."
  [{:keys [path query]}]
  (if (string/ends-with? path "/history")
    (for [n [4 3 2 1]]
      (change (* 10 n) (* 1000 n) (if (odd? n) "ann" "gone")))
    (if-some [{:keys [title blocks]} (versions (quot (or (:at query) (js/parseInt (last (string/split path #"/")))) 10))]
      (let [page {:uid "plan" :title title}]
        (if (= "/blocks" path)
          (map #(assoc % :page page) blocks)
          page))
      ::missing)))


(defn- reply!
  "Lets the server give an answer: a list, one thing, or that it is `::missing`."
  [{:keys [all? read on-success on-failure] :or {read wire/internal}} answer]
  (rf/dispatch (cond
                 (= ::missing answer) (conj on-failure {:status 404})
                 all?                 (conj on-success (mapv read answer))
                 :else                (conj on-success (read answer)))))


(defn- with-history
  "Runs `check` on the page Plan, as it is after the last change. `on-request` gets each
  request to the server."
  ([check] (with-history #(reply! % (answer %)) check))
  ([on-request check]
   (run-test-sync
     (d/reset-conn! db/dsdb @(common-db/create-conn))
     (doseq [op [(atomic-ops/make-page-new-op "Plan")
                 (atomic-ops/make-block-new-op "a" {:page/title "Plan" :relation :first})
                 (atomic-ops/make-block-save-op "a" "Buy paint")]]
       (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))
     (run! #(reset! % []) [sent toasts requests])
     (reset! frame nil)
     (rf/reg-fx :athens.features.sync.impl.effects/send! #(swap! sent conj %))
     (rf/reg-fx :toast #(swap! toasts conj %))
     (rf/reg-fx :api #(do (swap! requests conj (select-keys % [:path :query])) (on-request %)))
     (rf/reg-fx :navigate! (fn [[_ params]] (rf/dispatch [::went-to (:title params)])))
     (rf/reg-event-db ::went-to (fn [db [_ title id]] (assoc-in db [:current-route :path-params] {:title title :id id})))
     (reset! rf-db/app-db
             (-> {:current-route           {:path-params {:title "Elsewhere"}}
                  :users/directory         [#:user{:uid "ann" :display-name "Ann"}]
                  :remote/rollback-tx-data {}}
                 (session/account-changed {:user/display-name "Ann"})
                 (undo/reset)))
     (let [request-frame js/window.requestAnimationFrame]
       (set! js/window.requestAnimationFrame #(reset! frame %))
       (try (check)
            (finally (set! js/window.requestAnimationFrame request-frame)))))))


(defn- texts
  []
  (map :text (:lines (page-history/page))))


(defn- pass!
  "Lets `n` frames pass, and returns the pages that were seen."
  [n]
  (doall (for [i (range n)
               :let [f @frame]
               :when f]
           (do (reset! frame nil)
               (f (* 30 i))
               [(page-history/position) (page-history/page)]))))


(defn- page-now
  []
  (map :block/string (:block/children (common-db/get-internal-representation @db/dsdb [:node/title "Plan"]))))


(deftest no-history
  (with-history
    (fn []
      (testing "shows nothing"
        (is (nil? (page-history/title)))
        (is (nil? (page-history/page)))
        (is (= [] (page-history/changes)))
        (is (= 0 (page-history/position)))
        (is (= 1 (page-history/speed)))
        (is (false? (page-history/playing?))))
      (testing "takes no commands"
        (doseq [command! [page-history/play! page-history/pause! page-history/faster! page-history/restore! page-history/close! #(page-history/go-to! 2)]]
          (command!))
        (is (nil? (page-history/title)))
        (is (= [] @requests @sent))))))


(deftest opening
  (with-history
    (fn []
      (page-history/open! "Plan")
      (testing "goes to the page and shows its last change"
        (is (= "Plan" (page-history/title)))
        (is (= :ready (page-history/status)))
        (is (= 4 (page-history/position)))
        (is (= "The plan" (:title (page-history/page))))
        (is (= ["Buy paint"] (texts))))
      (testing "says when each change was made, and by whom if that is known"
        (is (= [{:time 1000 :author "Ann"} {:time 2000 :author nil} {:time 3000 :author "Ann"} {:time 4000 :author nil}]
               (page-history/changes))))
      (testing "shows it at either address of the page"
        (rf/dispatch [::went-to nil (common-db/get-page-uid @db/dsdb "Plan")])
        (is (= "Plan" (page-history/title))))
      (testing "ends when the reader goes to another page"
        (rf/dispatch [::went-to "Elsewhere"])
        (is (nil? (page-history/title)))))))


(deftest loading
  (testing "says so until the server has answered"
    (with-history
      (fn [_])
      (fn []
        (page-history/open! "Plan")
        (is (= :loading (page-history/status)))
        (is (nil? (page-history/page))))))
  (testing "says that it failed"
    (with-history
      (fn [{:keys [on-failure]}] (rf/dispatch (conj on-failure {:status 500})))
      (fn []
        (page-history/open! "Plan")
        (is (= :failed (page-history/status))))))
  (testing "says that no change is known"
    (with-history
      #(reply! % [])
      (fn []
        (page-history/open! "Plan")
        (is (= :empty (page-history/status))))))
  (testing "ignores what comes for a history that was closed"
    (let [waiting (atom [])]
      (with-history
        #(swap! waiting conj %)
        (fn []
          (page-history/open! "Plan")
          (page-history/open! "Plan")
          (reply! (first @waiting) [])
          (is (= :loading (page-history/status))))))))


(deftest going-to-a-change
  (with-history
    (fn []
      (page-history/open! "Plan")
      (testing "shows the page as it was then"
        (page-history/go-to! 2)
        (is (= 2 (page-history/position)))
        (is (= ["Buy pain"] (texts))))
      (testing "shows where the author wrote"
        (is (= {:uid "a" :caret 8} (:cursor (page-history/page)))))
      (testing "shows properties by name, and no comments"
        (page-history/go-to! 3)
        (is (= [{:uid "a" :depth 0 :key nil :text "Buy paint"}
                {:uid "p" :depth 1 :key "colour" :text "blue"}
                {:uid "b" :depth 0 :key nil :text "Ask Sam"}]
               (:lines (page-history/page)))))
      (testing "has the page before the first change at 0"
        (page-history/go-to! 0)
        (is (= [] (texts))))
      (testing "stays between the first and the last"
        (page-history/go-to! -3)
        (is (= 0 (page-history/position)))
        (page-history/go-to! 99)
        (is (= 4 (page-history/position))))
      (testing "asks for each version once"
        (is (= (count @requests) (count (distinct @requests))))))))


(deftest waiting-for-a-version
  (let [late (atom nil)]
    (with-history
      (fn [{:keys [query] :as request}]
        (if (= 20 (:at query)) (reset! late request) (reply! request (answer request))))
      (fn []
        (page-history/open! "Plan")
        (page-history/go-to! 2)
        (testing "shows the page before it meanwhile, and says so"
          (is (= 2 (page-history/position)))
          (is (= 4 (:number (page-history/page)))))
        (testing "restores nothing that is not there"
          (page-history/restore!)
          (is (= "Plan" (page-history/title)))
          (is (= [] @sent)))
        (reply! @late (answer @late))
        (is (= 2 (:number (page-history/page))))))))


(deftest playing
  (with-history
    (fn []
      (page-history/open! "Plan")
      (testing "starts over after the last change"
        (page-history/play!)
        (is (true? (page-history/playing?)))
        (is (= 0 (page-history/position))))
      (let [seen  (pass! 200)
            pages (map second seen)]
        (testing "types the text letter by letter"
          (is (= ["" "B" "Bu" "Buy" "Buy " "Buy p" "Buy pa" "Buy pai" "Buy pain" "Buy paint"]
                 (distinct (keep #(some-> (first (filter (comp #{"a"} :uid) (:lines %))) :text) pages)))))
        (testing "with the cursor behind it"
          (is (every? (fn [{:keys [lines cursor]}]
                        (or (nil? cursor)
                            (<= (:caret cursor) (count (:text (first (filter (comp #{(:uid cursor)} :uid) lines)))))))
                      pages)))
        (testing "goes forward only, and stops at the end"
          (is (apply <= (map first seen)))
          (is (= 4 (page-history/position)))
          (is (false? (page-history/playing?)))
          (is (= ["Buy paint"] (texts))))))))


(deftest speed
  (with-history
    (fn []
      (page-history/open! "Plan")
      (testing "goes 1, 2, 4 and back to 1"
        (is (= [1 2 4 1] (cons (page-history/speed)
                               (doall (repeatedly 3 #(do (page-history/faster!) (page-history/speed))))))))
      (let [frames (fn []
                     (page-history/play!)
                     (count (take-while (fn [[position _]] (< position 4)) (pass! 500))))
            slow   (frames)]
        (page-history/faster!)
        (testing "takes less time at 2"
          (is (< (* 1.7 (frames)) slow)))))))


(deftest pausing
  (with-history
    (fn []
      (page-history/open! "Plan")
      (page-history/go-to! 1)
      (page-history/play!)
      (pass! 4)
      (testing "stops at the end of the change that was playing"
        (is (< 1 (page-history/position) 2))
        (page-history/pause!)
        (is (false? (page-history/playing?)))
        (is (= 2 (page-history/position)))
        (is (= ["Buy pain"] (texts))))
      (testing "and stays there"
        (pass! 20)
        (is (= 2 (page-history/position)))))))


(deftest restoring
  (with-history
    (fn []
      (page-history/open! "Plan")
      (page-history/go-to! 3)
      (page-history/restore!)
      (testing "makes the page what it was, in one edit"
        (is (= ["Buy paint" "Ask Sam"] (page-now)))
        (is (= 1 (count @sent))))
      (testing "closes the history and says so"
        (is (nil? (page-history/title)))
        (is (= 1 (count @toasts))))
      (testing "keeps the name of the page"
        (is (nil? (common-db/get-page-uid @db/dsdb "The plan"))))
      (testing "is one step to undo"
        (rf/dispatch [:undo])
        (is (= ["Buy paint"] (page-now)))))))


(defn- apply-op!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(deftest when-the-page-changes-meanwhile
  (testing "a page that got another name is still the one that is shown and restored"
    (with-history
      (fn []
        (page-history/open! "Plan")
        (apply-op! (atomic-ops/make-page-rename-op "Plan" "Archive"))
        (apply-op! (atomic-ops/make-page-new-op "Plan"))
        (apply-op! (atomic-ops/make-block-new-op "other" {:page/title "Plan" :relation :first}))
        (page-history/go-to! 3)
        (is (= (common-db/get-page-uid @db/dsdb "Archive") (:near-block (:query (last @requests)))))
        (page-history/restore!)
        (is (= [""] (page-now)))
        (is (= ["Buy paint" "Ask Sam"]
               (map :block/string (:block/children (common-db/get-internal-representation @db/dsdb [:node/title "Archive"]))))))))
  (testing "a page that was deleted is not restored, and that is said"
    (with-history
      (fn []
        (page-history/open! "Plan")
        (page-history/go-to! 3)
        (apply-op! (atomic-ops/make-page-remove-op "Plan"))
        (page-history/restore!)
        (is (= [] @sent))
        (is (= 1 (count @toasts)))))))


(deftest long-histories
  (let [server (fn [{:keys [path query] :as ask}]
                 (reply! ask (if (string/ends-with? path "/history")
                               (for [n (range 100 0 -1)] (change n n "ann"))
                               [(block "a" (str (:at query)) :page {:uid "plan" :title "Plan"})])))]
    (testing "a page made by the first entry of the log has nothing before it"
      (with-history
        server
        (fn []
          (page-history/open! "Plan")
          (page-history/go-to! 1)
          (is (= ["1"] (texts)))
          (page-history/go-to! 0)
          (is (= [] (texts)))
          (is (not-any? #(= 0 (:at (:query %))) @requests)))))
    (testing "the page that is shown stays until the next one is there, however far that is"
      (let [late (atom nil)]
        (with-history
          #(if (= {:path "/blocks" :at 10} (assoc (select-keys (:query %) [:at]) :path (:path %))) (reset! late %) (server %))
          (fn []
            (page-history/open! "Plan")
            (page-history/go-to! 10)
            (is (= ["100"] (texts)))
            (server @late)
            (is (= ["10"] (texts)))))))))


(deftest closing
  (with-history
    (fn []
      (page-history/open! "Plan")
      (page-history/play!)
      (page-history/close!)
      (testing "shows the page again, and nothing plays on"
        (is (nil? (page-history/title)))
        (is (= [] (keep second (pass! 5))))
        (is (= ["Buy paint"] (page-now)))))))
