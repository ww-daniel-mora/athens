(ns athens.features.reactions.core-test
  "What `reactions` promises. Uses only its public functions, on screen."
  (:require
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider MenuContent MenuPositioner MenuRoot]]
    ["react" :as react]
    ["react-dom/client" :as react-dom-client]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.events.auth]
    [athens.events.users]
    [athens.features.graph.core           :as graph]
    [athens.features.reactions.core       :as reactions]
    [athens.features.records.core         :as records]
    [athens.subs]
    [athens.util                          :as util]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [clojure.string                       :as str]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]))


;; Uids like the app's own.
(def ^:private note "a1f3c9e20")
(def ^:private reply "c05e8b6d4")


(def ^:private ada "3f9c1a20-ada")
(def ^:private grace "8b2e7d44-grace")
(def ^:private gone "0d4b6f19-gone")


(def ^:private saved (atom nil))


(defn- edit-graph!
  [op]
  (atomic-resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :act (.-IS_REACT_ACT_ENVIRONMENT js/globalThis)})
             (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) true)
             (graph/forget!)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (edit-graph! (atomic-ops/make-page-new-op "Notes"))
             (doseq [uid [note reply]]
               (edit-graph! (atomic-ops/make-block-new-op uid {:page/title "Notes" :relation :last}))
               (edit-graph! (graph-ops/build-block-save-op @db/dsdb uid (str "text of " uid)))))
   :after  (fn []
             (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) (:act @saved))
             (d/reset-conn! db/dsdb (:dsdb @saved)))})


(defn- signed-in!
  "An app state where `me` is signed in, and Athens has reactions on."
  [me]
  (reset! rf-db/app-db {:something              "else"
                        :auth/current-user      {:user/uid me}
                        :auth/instance-features {:reactions true}
                        :users/directory        [{:user/uid ada :user/display-name "Ada Lovelace"}
                                                 {:user/uid grace :user/display-name "grace"}]})
  (rf/clear-subscription-cache!)
  (rf/reg-event-fx :resolve-transact-forward
                   (fn [_ [_ event]]
                     (atomic-resolver/resolve-transact! db/dsdb event)
                     nil)))


(defn- act!
  [f]
  (react/act (fn [] (f) (r/flush) js/undefined)))


(defn- on-screen
  "Calls `check` with a function that draws this hiccup, and draws it again, and with
  the element it is in."
  [check]
  (let [container (.createElement js/document "div")
        root      (atom nil)
        draw!     (fn [hiccup]
                    (act! #(.render @root (react/createElement ChakraProvider #js {:value theme} (r/as-element hiccup)))))]
    (.appendChild js/document.body container)
    (reset! root (.createRoot react-dom-client container))
    (try
      (check draw! container)
      (finally
        (act! #(.unmount @root))
        (.remove container)))))


(defn- chips
  "The text of each reaction on screen: the emoji and how many."
  [container]
  (->> (array-seq (.querySelectorAll container ".block-reactions button"))
       (map #(.-textContent %))
       ;; The last button opens the picker, and has no text.
       (remove str/blank?)))


(defn- tap!
  [element]
  (act! #(.click element)))


(defn- chip
  [container icon]
  (->> (array-seq (.querySelectorAll container ".block-reactions button"))
       (filter #(str/starts-with? (.-textContent %) icon))
       first))


(defn- hold!
  "Holds a finger on `element`, which opens its tooltip."
  [element]
  (act! (fn []
          (.dispatchEvent element (js/PointerEvent. "pointerdown" #js {:bubbles true :pointerType "touch"}))
          (.dispatchEvent element (js/MouseEvent. "contextmenu" #js {:bubbles true :cancelable true})))))


(defn- told
  "The text of the open tooltips."
  []
  (->> (array-seq (.querySelectorAll js/document "[data-scope=tooltip][data-part=content]"))
       (map #(.-textContent %))
       (remove str/blank?)
       (str/join "|")))


(defn- reacted
  "Who put each emoji on the block, as the graph has it."
  [uid]
  (into {}
        (map (fn [[emoji block]]
               [emoji (set (keys (:block/properties block)))]))
        (-> (common-db/get-block-property-document @db/dsdb [:block/uid uid])
            (get ":reactions")
            :block/properties)))


(defn- reactions-property
  [uid]
  (get (common-db/get-block-property-document @db/dsdb [:block/uid uid]) ":reactions"))


(defn- react!
  "Puts the reaction of `person` on the block, as `menu` or `shown` would."
  [uid emoji person]
  (let [[leaf-uid path-ops] (graph-ops/build-path @db/dsdb uid [":reactions" emoji person])]
    (run! edit-graph! path-ops)
    (edit-graph! (graph-ops/build-block-save-op @db/dsdb leaf-uid ""))))


(defn- properties
  [uid]
  (:block/properties (common-db/get-block-document @db/dsdb [:block/uid uid])))


(defn- at
  "A reaction made at this time."
  [ms]
  {:block/edits [{:event/time {:time/ts ms}}]})


(def ^:private given
  {":reactions" {:block/properties
                 {"👎" {:block/properties {gone (at 50)}}
                  "👍" {:block/properties {grace (at 30) ada (at 10) gone (at 20)}}}}})


(deftest drawing-the-reactions
  (run-test-sync
    (signed-in! ada)
    (on-screen
      (fn [draw! container]
        (testing "draws each emoji with how many people reacted with it"
          (draw! [reactions/shown note given])
          (is (= ["👍3" "👎1"] (chips container))))
        (testing "draws nothing when there are none"
          (doseq [none [nil {} {":other" {}} {":reactions" {}} {":reactions" {:block/properties {}}}]]
            (draw! [reactions/shown note none])
            (is (= "" (.-textContent container)))
            (is (nil? (.querySelector container "button")))))
        (testing "draws nothing when this Athens has reactions off"
          (draw! [reactions/shown note given])
          (act! #(swap! rf-db/app-db assoc :auth/instance-features {:reactions false}))
          (is (nil? (.querySelector container "button")))
          (act! #(swap! rf-db/app-db assoc :auth/instance-features {:reactions true}))
          (is (= ["👍3" "👎1"] (chips container))))))))


(defn- soon
  "Calls `f` once the screen has followed what was done."
  [f]
  (js/setTimeout f 100))


(deftest naming-who-reacted
  (async done
         (let [restore   (rf/make-restore-fn)
               app-db    @rf-db/app-db
               container (.createElement js/document "div")
               _         (signed-in! ada)
               _         (.appendChild js/document.body container)
               root      (.createRoot react-dom-client container)
               ;; Waits without `act`, which does not wait for the tooltip.
               hold-on   (fn [icon f]
                           (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) true)
                           (hold! (chip container icon))
                           (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) false)
                           (soon f))]
           (act! #(.render root (react/createElement ChakraProvider #js {:value theme}
                                                     (r/as-element [reactions/shown note given]))))
           (hold-on
             "👍"
             (fn []
               (testing "names them, the first to react first, and one without an account by its uid"
                 (is (= "Ada Lovelace, 0d4b6f19-gone, and grace reacted with 👍" (told))))
               (hold-on
                 "👎"
                 (fn []
                   (is (str/includes? (told) "0d4b6f19-gone reacted with 👎"))
                   (swap! rf-db/app-db update :users/directory conj {:user/uid gone :user/display-name "Linus"})
                   (r/flush)
                   (soon (fn []
                           (testing "the names follow the list of accounts"
                             (is (str/includes? (told) "Linus reacted with 👎")))
                           (.unmount root)
                           (.remove container)
                           (restore)
                           (reset! rf-db/app-db app-db)
                           (done))))))))))


(deftest tapping-a-reaction
  (run-test-sync
    (signed-in! ada)
    (react! note "👍" grace)
    (react! reply "👎" grace)
    (on-screen
      (fn [draw! container]
        (let [again! #(draw! [reactions/shown note (properties note)])]
          (again!)
          (testing "adds your own to one that others have, under the stored names"
            (tap! (chip container "👍"))
            (is (= {"👍" #{ada grace}} (reacted note))))
          (testing "removes your own, and no other"
            (again!)
            (is (= ["👍2"] (chips container)))
            (tap! (chip container "👍"))
            (is (= {"👍" #{grace}} (reacted note))))
          (testing "changes only the block it is on"
            (is (= {"👎" #{grace}} (reacted reply)))
            (is (= (str "text of " note) (common-db/get-block-string @db/dsdb note))))
          (testing "removes what is empty after the last one of an emoji"
            (react! note "👎" ada)
            (again!)
            (tap! (chip container "👎"))
            (is (= #{"👍"} (set (keys (reacted note))))))
          (testing "removes all of it after the last reaction"
            (signed-in! grace)
            (again!)
            (tap! (chip container "👍"))
            (is (nil? (reactions-property note)))
            (is (= (str "text of " note) (common-db/get-block-string @db/dsdb note)))))))))


(deftest picking-another-emoji
  (run-test-sync
    (signed-in! ada)
    (react! note "👍" grace)
    (on-screen
      (fn [draw! container]
        (draw! [reactions/shown note (properties note)])
        (tap! (.querySelector container ".block-reactions button:last-child"))
        (testing "the picker adds any other emoji as your own"
          (let [picker (.querySelector js/document "emoji-picker")]
            (act! #(.dispatchEvent picker (js/CustomEvent. "emoji-click" #js {:detail #js {:unicode "🦊"}})))
            (is (= {"👍" #{grace} "🦊" #{ada}} (reacted note)))))))))


(defn- menu-on-screen
  [draw! uid]
  (draw! [:> MenuRoot {:open true}
          [:> MenuPositioner
           [:> MenuContent
            [reactions/menu uid]]]]))


(defn- choices
  []
  (array-seq (.querySelectorAll js/document "[role=menuitem]")))


(defn- choose!
  [icon]
  (tap! (first (filter #(= icon (.-textContent %)) (choices)))))


(deftest choosing-a-reaction-in-a-menu
  (run-test-sync
    (signed-in! ada)
    (react! reply "👎" grace)
    (on-screen
      (fn [draw! _]
        (menu-on-screen draw! note)
        (testing "draws the choice under its heading"
          (is (= "Add reaction" (.-textContent (.querySelector js/document "[data-part=item-group-label]"))))
          (is (= ["👍" "👎" "❤️" "🔥" "😂" "😲" "😢" "😡"] (map #(.-textContent %) (choices)))))
        (testing "a choice adds your reaction, under the stored names"
          (choose! "👍")
          (choose! "❤️")
          (is (= {"👍" #{ada} "❤️" #{ada}} (reacted note))))
        (testing "a choice removes it when you have it"
          (choose! "❤️")
          (is (= {"👍" #{ada}} (reacted note)))
          (choose! "👍")
          (is (nil? (reactions-property note))))
        (testing "changes only the block it is for"
          (menu-on-screen draw! reply)
          (choose! "👎")
          (is (= {"👎" #{ada grace}} (reacted reply)))
          (is (nil? (reactions-property note))))
        (testing "draws nothing when this Athens has reactions off, and a view follows"
          (act! #(swap! rf-db/app-db assoc :auth/instance-features {:reactions false}))
          (is (= 0 (count (choices))))
          (is (nil? (.querySelector js/document "[data-part=item-group-label]")))
          (act! #(swap! rf-db/app-db assoc :auth/instance-features {:reactions true}))
          (is (= 8 (count (choices)))))))))


(defn- with-a-part-of-the-graph!
  "Leaves this browser with the page and the block `uid` only, and no connection."
  [uid]
  (let [server @db/dsdb
        change {:put (conj (vec (records/pages server)) (records/of server uid))}]
    (d/reset-conn! db/dsdb (records/graph (records/pages server)))
    (d/transact! db/dsdb (records/tx @db/dsdb change))
    (graph/told! @db/dsdb change change)))


(deftest choosing-a-reaction-without-a-connection
  (run-test-sync
    (signed-in! ada)
    (with-a-part-of-the-graph! note)
    (let [toast util/toast
          said  (atom 0)]
      (set! util/toast (fn [_] (swap! said inc)))
      (try
        (on-screen
          (fn [draw! _]
            (menu-on-screen draw! note)
            (testing "a choice in the menu needs only its block to be here"
              (choose! "👍")
              (is (= [{"👍" #{ada}} 0] [(reacted note) @said])))))
        (finally
          (set! util/toast toast)
          (graph/forget!))))))
