(ns athens.features.editor.impl.template-test
  "Picking a template whose blocks are not here yet."
  (:require
    [athens.common-db                      :as common-db]
    [athens.common-events                  :as common-events]
    [athens.common-events.graph.atomic     :as atomic-ops]
    [athens.common-events.resolver.atomic  :as resolver]
    [athens.db                             :as db]
    [athens.features.editor.impl.keydown   :as textarea-keydown]
    [athens.features.graph.core            :as graph]
    [athens.features.records.core          :as records]
    [cljs.test                             :refer-macros [async deftest is use-fixtures]]
    [datascript.core                       :as d]
    [re-frame.core                         :as rf]))


(def ^:private saved (atom nil))
(def ^:private pasted (atom []))


(def ^:private server
  (reduce (fn [db op] (:db (resolver/apply-event db (common-events/build-atomic-event op))))
          common-db/empty-db
          [(atomic-ops/make-page-new-op "template")
           (atomic-ops/make-block-new-op "t1" {:page/title "template" :relation :first})
           (atomic-ops/make-block-new-op "t2" {:block/uid "t1" :relation :first})
           (atomic-ops/make-block-save-op "t2" "step one")]))


(defn- comes!
  [records]
  (let [change {:put records}]
    (d/transact! db/dsdb (records/tx @db/dsdb change))
    (graph/told! @db/dsdb change change)))


(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :restore (rf/make-restore-fn)})
             (reset! pasted [])
             (d/reset-conn! db/dsdb common-db/empty-db)
             (graph/forget!)
             (graph/on-missing! (constantly true))
             (comes! (records/pages server))
             (rf/reg-event-fx :paste-internal (fn [_ [_ _ text _]] (swap! pasted conj text) nil)))
   :after  (fn []
             ((:restore @saved))
             (graph/forget!)
             (graph/on-missing! (constantly false))
             (d/reset-conn! db/dsdb (:dsdb @saved)))})


(defn- after-picking
  "Calls `check` with the text of the editor and its caret when the template came after
  `meanwhile!`."
  [meanwhile! check]
  (async done
         (let [target (.createElement js/document "textarea")
               text   (atom "a ;;my b")
               type!  (fn [string caret]
                        (set! (.-value target) string)
                        (reset! text string)
                        (.setSelectionRange target caret caret))]
           (.append (.-body js/document) target)
           (.focus target)
           (type! "a ;;my b" 6)
           (#'textarea-keydown/complete-template! "b1" {:read-value text :update-fn #(reset! text %)}
                                                  target {:from 2 :end 6 :value "a ;;my b"} {:block/uid "t1"})
           (meanwhile! type! target)
           (comes! (map #(records/of server %) ["t1" "t2"]))
           (graph/answered! {:near "t1"})
           (js/setTimeout (fn []
                            (check [(.-value target) @text (.-selectionStart target)])
                            (.remove target)
                            (done))
                          50))))


(deftest a-template-that-comes-later
  (after-picking (constantly nil)
                 #(is (= ["a  b" "a  b" 2] %) "goes in the place of what found it")))


(deftest what-is-typed-until-a-template-comes
  (after-picking (fn [type! _] (type! "a ;;my b and more" 17))
                 #(is (= ["a  b and more" "a  b and more" 13] %) "stays")))


(deftest a-template-that-comes-when-what-found-it-is-gone
  (after-picking (fn [type! _] (type! "other" 5))
                 #(is (= ["other" "other" 5] %) "stays away")))


(deftest a-template-that-comes-when-the-editor-is-left
  (after-picking (fn [_ target] (.blur target))
                 #(is (= "a ;;my b" (first %)) "stays away")))
