(ns athens.features.outline.impl.plain-typed-test
  (:require
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.events]
    [athens.features.editor.core          :as editor]
    [athens.features.graph.core           :as graph]
    [athens.features.outline.impl.plain   :as view]
    [athens.features.records.core         :as records]
    [athens.lib.undo.core                 :as undo]
    [cljs.test                            :refer-macros [async deftest is]]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]
    [reagent.dom.client                   :as rdom]))


(defn- text
  []
  (common-db/get-block-string @db/dsdb "b1"))


(defn- live-block
  []
  [view/zoomed-in-view-el nil (select-keys (graph/block "b1") [:block/uid :block/string]) {}])


(defn- wait
  [ms]
  (js/Promise. (fn [ok] (js/setTimeout ok ms))))


(defn- from-phone!
  [string]
  (let [ev (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" string))
        {:keys [db tx-data]} (atomic-resolver/apply-event @db/dsdb ev)
        sq (inc (get-in @rf-db/app-db [:remote/position :seq]))]
    (rf/dispatch-sync [:athens.features.sync.impl.events/apply-change (assoc (records/changed @db/dsdb db tx-data) :id (:event/id ev) :seq sq)])))


(deftest text-is-saved-when-the-page-is-hidden
  (async done
         (let [old-ds @db/dsdb old-app @rf-db/app-db
               conn (common-db/create-conn)
               el   (js/document.createElement "div")
               root (do (js/document.body.appendChild el) (rdom/create-root el))
               area #(.querySelector el "textarea")
               told (atom [])
               restore (rf/make-restore-fn)]
           (doseq [op [(atomic-ops/make-page-new-op "Page")
                       (atomic-ops/make-block-new-op "b1" {:page/title "Page" :relation :first})
                       (atomic-ops/make-block-save-op "b1" "original")]]
             (atomic-resolver/resolve-transact! conn (common-events/build-atomic-event op)))
           (d/reset-conn! db/dsdb @conn)
           (reset! rf-db/app-db (undo/reset {:current-route {:template "/home"} :remote/position {:log-id "log" :seq 0}}))
           (graph/follow!)
           (rf/reg-event-fx :check-for-mentions (fn [_ [_ & what]] (swap! told conj what) nil))
           (rdom/render root [:> ChakraProvider {:value theme}
                              [live-block]])
           (-> (wait 500)
               (.then #(do (.focus (area)) (wait 100)))
               ;; In a page on screen the change is drawn.
               (.then #(do (from-phone! "phone 1") (wait 200)))
               (.then #(do (editor/save-typed!)
                           (is (= "phone 1" (.-value (area))) "it is drawn")
                           (is (= "phone 1" (text)))
                           ;; In one that is hidden it is not.
                           (from-phone! "phone 2")
                           (editor/save-typed!)
                           (is (= "phone 2" (text)) "text of someone else that is not drawn yet stays")
                           (wait 300)))
               ;; Text with a mention.
               (.then #(do (reset! told [])
                           (let [a (area)]
                             (.call (.-set (js/Object.getOwnPropertyDescriptor js/HTMLTextAreaElement.prototype "value")) a "hi [[@Bob]]")
                             (.dispatchEvent a (js/Event. "input" #js {:bubbles true})))
                           (editor/save-typed!)
                           (wait 2600)))
               (.then #(do (.blur (area)) (wait 200)))
               (.then #(do (is (= "hi [[@Bob]]" (text)))
                           (is (= [["b1" "hi [[@Bob]]"]] @told) "who is mentioned hears of it")))
               (.catch #(is (nil? %) (.-stack %)))
               (.finally (fn []
                           (rdom/unmount root) (.remove el) (restore) (graph/pause!) (graph/forget!)
                           (d/reset-conn! db/dsdb old-ds) (reset! rf-db/app-db old-app) (done)))))))


(deftest an-editor-that-goes-away
  (async done
         (let [old-ds @db/dsdb old-app @rf-db/app-db
               conn (common-db/create-conn)
               el   (js/document.createElement "div")
               root (do (js/document.body.appendChild el) (rdom/create-root el))
               area #(.querySelector el "textarea")
               place (r/atom "first")
               restore (rf/make-restore-fn)
               type! (fn [string]
                       (.call (.-set (js/Object.getOwnPropertyDescriptor js/HTMLTextAreaElement.prototype "value")) (area) string)
                       (.dispatchEvent (area) (js/Event. "input" #js {:bubbles true})))]
           (doseq [op [(atomic-ops/make-page-new-op "Page")
                       (atomic-ops/make-block-new-op "b1" {:page/title "Page" :relation :first})
                       (atomic-ops/make-block-save-op "b1" "original")]]
             (atomic-resolver/resolve-transact! conn (common-events/build-atomic-event op)))
           (d/reset-conn! db/dsdb @conn)
           (reset! rf-db/app-db (undo/reset {:current-route {:template "/home"} :remote/position {:log-id "log" :seq 0}}))
           (graph/follow!)
           (rf/reg-event-fx :check-for-mentions (fn [_ _] nil))
           (rf/reg-event-fx :resolve-transact-forward
                            (fn [_ [_ event]]
                              (atomic-resolver/resolve-transact! db/dsdb event)
                              nil))
           (rdom/render root [:> ChakraProvider {:value theme}
                              [(fn [] (when @place ^{:key @place} [:div [live-block]]))]])
           (-> (wait 500)
               (.then #(do (.focus (area)) (wait 100)))
               ;; A move replaces the editor.
               (.then #(do (type! "typed") (.setSelectionRange (area) 2 3) (reset! place "second") (wait 200)))
               (.then #(do (is (= "typed" (text)) "what waits is saved")
                           (is (identical? (area) (.-activeElement js/document)) "the new editor has the focus")
                           (is (= ["typed" 2 3] [(.-value (area)) (.-selectionStart (area)) (.-selectionEnd (area))])
                               "with the text and the selection")
                           (type! "typed more")
                           (reset! place nil)
                           (wait 100)))
               (.then #(do (is (= "typed more" (text)) "what waits is saved when it closes")
                           (atomic-resolver/resolve-transact!
                             db/dsdb (common-events/build-atomic-event (atomic-ops/make-block-save-op "b1" "from phone")))
                           (wait 2500)))
               (.then #(is (= "from phone" (text)) "nothing is saved later"))
               (.catch #(is (nil? %) (.-stack %)))
               (.finally (fn []
                           (rdom/unmount root) (.remove el) (restore) (graph/pause!) (graph/forget!)
                           (d/reset-conn! db/dsdb old-ds) (reset! rf-db/app-db old-app) (done)))))))
