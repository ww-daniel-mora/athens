(ns ^:no-doc athens.features.dictation.impl.writer
  "Puts a spoken text where it was spoken for."
  (:require
    ["/components/utils/isTextField" :refer [isTextField]]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as common.utils]
    [athens.db                            :as db]
    [athens.editing                       :as editing]
    [athens.editor-elements               :as editor-elements]
    [athens.lib.dates.core                :as dates]
    [athens.lib.embeds.core               :as embeds]
    [athens.router                        :as router]
    [athens.screen                        :as screen]
    [athens.util                          :as util]
    [clojure.string                       :as str]
    [re-frame.core                        :as rf]
    [reagent.core                         :as r]))


(defn- fit
  "Where `text` goes in `value`, and the text with the spaces it needs there:
  `[place text]`. The place is after `before`, or the end when `value` starts
  with something else."
  [value before text]
  (let [place (count (if (str/starts-with? value before) before value))
        left  (subs value 0 place)
        right (subs value place)]
    [place (str (when (re-find #"[^\s(\[{\"'“‘]$" left) " ")
                text
                (when (re-find #"^[^\s.,;:!?)\]}\"'”’]" right) " "))]))


(defn- after-insert
  "Where the caret or an end of the selection at `at` goes."
  [at place length]
  (if (< at place) at (+ at length)))


(defn- write-in-editor!
  [textarea before text]
  (let [[place text] (fit (.-value textarea) before text)
        start        (after-insert (.-selectionStart textarea) place (count text))
        end          (after-insert (.-selectionEnd textarea) place (count text))]
    (if (identical? textarea (.-activeElement js/document))
      ;; This way the browser's own undo knows about it.
      (do (.setSelectionRange textarea place place)
          (.execCommand js/document "insertText" false text))
      (do (.setRangeText textarea text place place)
          (.dispatchEvent textarea (js/InputEvent. "input" #js {:bubbles true :inputType "insertText"}))))
    (.setSelectionRange textarea start end)))


(defn write!
  "Puts `text` into the block `uid`, after the text `before`. Returns false when
  the block is gone."
  [{:keys [uid before]} text]
  (let [saved-uid (embeds/own-uid uid)
        editor    (or (editor-elements/editor uid) (editor-elements/editor saved-uid))
        saved     (common-db/get-block-string @db/dsdb saved-uid)]
    (cond
      editor (do (write-in-editor! editor before text) true)
      saved  (let [[place text] (fit saved before text)]
               (db/transact-state-for-uid saved-uid
                                          (str (subs saved 0 place) text (subs saved place))
                                          :dictation)
               true)
      :else  false)))


(defn- parent
  "The uid of what the new block goes under, or nil when it is not there."
  [{:keys [under page]}]
  (let [uid (or under (common-db/get-page-uid @db/dsdb page))]
    (when (and uid (common-db/known? @db/dsdb uid))
      uid)))


(defn reads
  "What `add!` reads of the graph, for `graph/when-here!`."
  [{:keys [under page]}]
  (when-let [uid (or under (common-db/get-page-uid @db/dsdb page))]
    [[:block uid]]))


(defn- empty-end
  "The last block under `parent-uid`, if nothing is in it."
  [parent-uid]
  (let [uid (peek (vec (common-db/get-children-uids @db/dsdb [:block/uid parent-uid])))]
    (when (and uid
               (str/blank? (common-db/get-block-string @db/dsdb uid))
               (str/blank? (some-> (editor-elements/editor uid) .-value))
               (empty? (common-db/sorted-prop+children-uids @db/dsdb [:block/uid uid])))
      uid)))


(defn- block-element
  [uid]
  (.querySelector js/document (str ".block-container[data-uid='" uid "']")))


(defn- in-view?
  "Is all of `element` on the screen, and not behind the bar at the bottom?"
  [element]
  (let [rect (.getBoundingClientRect element)
        bar  (.querySelector js/document ".bottom-bar")]
    (and (pos? (.-height rect))
         (<= 0 (.-top rect))
         (<= (.-bottom rect) (if bar
                               (.-top (.getBoundingClientRect bar))
                               (.-innerHeight js/window))))))


(defn- show!
  [uid parent-uid]
  (if-let [element (block-element uid)]
    (.scrollIntoView element #js {:block "center"})
    (router/navigate-uid parent-uid)))


(defn- busy?
  "Does someone write somewhere? A caret that Athens put in a block does not count."
  []
  (let [element (.-activeElement js/document)
        [uid]   (editor-elements/focused)]
    (and (isTextField element)
         (not (and uid (editing/put-by-athens? uid))))))


;; Someone who sees the new block can go on writing in it. Others are told where it is.
(rf/reg-fx
  ::show-added!
  (fn [{:keys [uid parent-uid length]}]
    (r/after-render
      (fn []
        (if (some-> (block-element uid) in-view?)
          ;; A script cannot open the keyboard of a phone.
          (when-not (or (busy?) (screen/coarse-pointer?))
            (rf/dispatch [:editing/uid uid length]))
          (util/toast (clj->js {:status   "success"
                                :title    (str "Added to "
                                               (cond
                                                 (= parent-uid (:uid (dates/get-day))) "today’s note"
                                                 :else (or (:node/title (db/get-root-parent-page parent-uid))
                                                           "the page")))
                                :duration 10000
                                :action   {:label   "Show"
                                           :onClick #(show! uid parent-uid)}})))))))


(rf/reg-event-fx
  ::added
  (fn [_ [_ uid place length]]
    (when-let [parent-uid (parent place)]
      {::show-added! {:uid uid :parent-uid parent-uid :length length}})))


(defn add!
  "Puts `text` into a new block at the end of the page or block of `place`, or into the
  last one there when that is empty. Returns false when the page or block is gone."
  [{:keys [under page] :as place} text]
  (let [parent-uid (parent place)
        last-uid   (some-> parent-uid empty-end)
        new-uid    (common.utils/gen-block-uid)]
    (cond
      (and under (not parent-uid))
      false

      last-uid
      (do (write! {:uid last-uid :before ""} text)
          (rf/dispatch [::added last-uid place (count text)])
          true)

      :else
      (let [db       @db/dsdb
            position (common-db/compat-position db (if parent-uid
                                                     {:block/uid parent-uid :relation :last}
                                                     {:page/title page :relation :last}))]
        (rf/dispatch [:resolve-transact-forward
                      (common-events/build-atomic-event
                        (composite-ops/make-consequence-op
                          {:op/type :dictation}
                          [(graph-ops/build-block-new-op db new-uid position)
                           (graph-ops/build-block-save-op db new-uid text)]))])
        (rf/dispatch [:check-for-mentions new-uid text])
        (rf/dispatch [::added new-uid place (count text)])
        true))))
