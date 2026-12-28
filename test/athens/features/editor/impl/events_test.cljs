(ns athens.features.editor.impl.events-test
  "Moving the cursor, pasting and uploading."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.editor.impl.events]
    [athens.features.graph.core           :as graph]
    [athens.features.records.core         :as records]
    [athens.lib.editor-elements.core      :as editor-elements]
    [athens.lib.embeds.core               :as embeds]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(def ^:private saved (atom nil))


(defn- edit-graph!
  [op]
  (resolver/resolve-transact! db/dsdb (common-events/build-atomic-event op)))


;; Notes
;;   alpha9001 "alpha"
;;     child9002 "child"
;;   empty9003 ""
(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :app-db @rf-db/app-db :restore (rf/make-restore-fn)})
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (graph/follow!)
             (edit-graph! (atomic-ops/make-page-new-op "Notes"))
             (doseq [[uid position string] [["alpha9001" {:page/title "Notes" :relation :last} "alpha"]
                                            ["child9002" {:block/uid "alpha9001" :relation :last} "child"]
                                            ["empty9003" {:page/title "Notes" :relation :last} ""]]]
               (edit-graph! (atomic-ops/make-block-new-op uid position))
               (edit-graph! (graph-ops/build-block-save-op @db/dsdb uid string))))
   :after  (fn []
             ((:restore @saved))
             (graph/pause!)
             (graph/forget!)
             (graph/on-missing! (constantly false))
             (d/reset-conn! db/dsdb (:dsdb @saved))
             (reset! rf-db/app-db (:app-db @saved)))})


(defn- string-of
  [uid]
  (common-db/get-block-string @db/dsdb uid))


(defn- with-textarea
  "Calls `f` with a focused `textarea` that holds `text`, with the cursor at `caret`."
  [text caret f]
  (let [textarea (js/document.createElement "textarea")]
    (set! (.-value textarea) text)
    (js/document.body.appendChild textarea)
    (.focus textarea)
    (.setSelectionRange textarea caret caret)
    (try
      (f textarea)
      (finally (.remove textarea)))))


(defn- editor!
  "Puts an editor of `uid` on the page. Returns it and a function that removes it."
  [uid]
  (let [textarea (js/document.createElement "textarea")
        _        (set! (.-id textarea) (editor-elements/editor-id uid))
        _        (js/document.body.appendChild textarea)
        gone!    (editor-elements/register! (.-id textarea) textarea)]
    [textarea (fn [] (gone!) (.remove textarea))]))


(deftest pasting-verbatim
  (testing "puts the text at the cursor and keeps what is on both sides"
    (doseq [[at caret string expected] [["the start" 0 "alpha" "Xalpha"]
                                        ["the middle" 2 "alpha" "alXpha"]
                                        ["the end" 5 "alpha" "alphaX"]
                                        ["an empty block" 0 "" "X"]]]
      (run-test-sync
        (with-textarea string caret
          (fn [_]
            (rf/dispatch [:paste-verbatim "alpha9001" "X"])
            (is (= expected (string-of "alpha9001")) at)))))))


(def ^:private blocks
  [{:block/uid "paste0001" :block/string "pasted" :block/open true :block/order "a5"}
   {:block/uid "paste0002" :block/string "and more" :block/open true :block/order "a6"}])


(deftest pasting-blocks
  (testing "puts the cursor in the first new block, also from an embed"
    (run-test-sync
      (reset! rf-db/app-db {})
      (rf/dispatch [:paste-internal (embeds/inside "alpha9001" "5e1") "alpha" blocks])
      (let [uid (:editing/uid @rf-db/app-db)]
        (is (= "pasted" (some-> uid string-of)))))))


(deftest pasting-blocks-into-what-is-not-here
  (async done
         (let [server @db/dsdb
               said   (fn [put] {:put put :remove []})
               start  (vec (records/pages server))
               sent   (atom [])]
           (d/reset-conn! db/dsdb (records/graph start))
           (graph/told! @db/dsdb (said start) (said start))
           (graph/on-missing! (constantly true))
           (rf/reg-event-fx :resolve-transact-forward (fn [_ [_ event]] (swap! sent conj event) nil))
           (try
             (rf/dispatch-sync [:paste-internal "empty9003" "" blocks])
             (catch :default e
               (is (nil? (ex-message e)) "does not work it out without the block")))
           (testing "waits for the block"
             (is (empty? @sent)))
           (let [change (said (records/all server))]
             (d/transact! db/dsdb (records/tx @db/dsdb change))
             (graph/told! @db/dsdb change change)
             (graph/answered! {:near "empty9003"}))
           (js/setTimeout (fn []
                            (testing "and is made when it is here"
                              (is (= 1 (count @sent))))
                            (done))
                          100))))


(deftest moving-to-the-first-block
  (run-test-sync
    (reset! rf-db/app-db {})
    (testing "[:editing/first-child uid] puts the cursor in the first block under it"
      (rf/dispatch [:editing/first-child (common-db/get-page-uid @db/dsdb "Notes")])
      (is (= "alpha9001" (:editing/uid @rf-db/app-db))))))


(deftest what-presence-hears
  (testing "is the uid of the block, without the embed around it"
    (run-test-sync
      (let [heard (atom [])]
        (rf/reg-event-fx :presence/send-update (fn [_ [_ update]] (swap! heard conj update) nil))
        (rf/dispatch [:editing/uid (embeds/inside "alpha9001" "5e1")])
        (is (= [{:block-uid "alpha9001"}] @heard))))))


(deftest leaving-the-editor
  (testing "takes the focus from the editor"
    (let [[textarea remove!] (editor! "alpha9001")]
      (try
        (run-test-sync
          (.focus textarea)
          (rf/dispatch [:editing/uid nil])
          (is (not (identical? textarea (.-activeElement js/document)))))
        (finally (remove!)))))
  (testing "leaves another field alone"
    (with-textarea "" 0
      (fn [field]
        (run-test-sync
          (rf/dispatch [:editing/uid nil])
          (is (identical? field (.-activeElement js/document))))))))


(deftest an-embed-that-was-drawn-again
  (testing "gets the cursor in its new editor"
    (let [[textarea remove!] (editor! (embeds/inside "alpha9001" "new1"))]
      (try
        (run-test-sync
          (rf/dispatch [:editing/uid (embeds/inside "alpha9001" "old1") 0])
          (is (identical? textarea (.-activeElement js/document))))
        (finally (remove!))))))


(deftest an-editor-that-comes-later
  (async done
         (let [made (atom nil)]
           (rf/dispatch-sync [:editing/uid "alpha9001" 0])
           (js/requestAnimationFrame
             (fn []
               (js/requestAnimationFrame
                 (fn []
                   (reset! made (editor! "alpha9001"))
                   (js/setTimeout (fn []
                                    (let [[textarea remove!] @made]
                                      (testing "gets the cursor once it is on the page"
                                        (is (identical? textarea (.-activeElement js/document))))
                                      (remove!)
                                      (done)))
                                  100))))))))


(deftest a-pasted-image
  (testing "is written between the text before and after it"
    (run-test-sync
      (let [got (atom nil)]
        (rf/dispatch [:paste-image/success "ab" "cd" #(reset! got %) {:hash "h1"}])
        (is (= "ab![](/api/v1/assets/h1)cd" @got))))))


(deftest an-upload
  (testing "is written at the given place, an image as an image"
    (doseq [[content-type expected] [["image/png" "ab![](/api/v1/assets/h1)cd"]
                                     ["application/pdf" "ab[a.pdf](/api/v1/assets/h1)cd"]]]
      (with-textarea "abcd" 4
        (fn [field]
          (run-test-sync
            (rf/dispatch [:upload-attachment/success field 2 {:hash "h1" :filename "a.pdf" :content-type content-type}])
            (is (= expected (.-value field)))))))))
