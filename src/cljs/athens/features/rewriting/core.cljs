(ns athens.features.rewriting.core
  "Clean up and Summarize: the server's language model writes the text of a block
  again.

  This takes a while, and the user can go on working. A message shows that it is
  going on. The change is one step to undo. A block that changed meanwhile stays as
  it is, and a message says so. A message also says why there is no new text.

  Load this library to get its entries in the \"/\" menu."
  (:require
    ["/components/Icons/Icons"         :refer [CleanUpIcon SummarizeIcon]]
    ["@chakra-ui/react"                :refer [MenuItem]]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.composite :as composite-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common.utils                  :as utils]
    [athens.db                            :as db]
    [athens.events.when-here              :as when-here]
    [athens.features.editor.core          :as editor]
    [athens.features.outline.core         :as outline]
    [athens.features.queries.core         :as queries]
    [athens.features.session.core         :as session]
    [athens.lib.editor-elements.core      :as editor-elements]
    [athens.lib.embeds.core               :as embeds]
    [athens.util                          :as util]
    [clojure.string                       :as str]
    [re-frame.core                        :as rf]))


(def ^:private titles
  {"cleanUp" "Cleaning up"
   "summary" "Summarizing"})


(rf/reg-fx ::dismiss! util/dismiss-toast)


(defn- tell
  [status title description]
  (clj->js {:status status :title title :description description}))


(defn- untouched?
  "Whether the block `uid` still has `text`, in the graph and in its editor."
  [uid text]
  (and (= text (common-db/get-block-string @db/dsdb uid))
       (every? #(= text (.-value %))
               (keep #(% uid) [editor-elements/editor editor-elements/embedded-editor]))))


(defn- summary-op
  "Makes `summary` the text of the block, and `text` that of a new first block in it."
  [db uid text summary]
  (let [child (utils/gen-block-uid)]
    (composite-ops/make-consequence-op
      {:op/type :block/summarize}
      [(atomic-ops/make-block-new-op child {:block/uid uid :relation :first})
       (atomic-ops/make-block-save-op child text)
       (graph-ops/build-block-save-op db uid summary)])))


(rf/reg-event-fx
  ::rewrite
  (fn [{:keys [db]} [_ kind uid]]
    (let [text (common-db/get-block-string @db/dsdb uid)]
      (cond
        (contains? (::going-on db) uid)
        nil

        (or (nil? text) (some-> (editor-elements/editor uid) editor-elements/cancellable?))
        {:toast (tell "info" "Finish this text first" "Only a saved block can be written again.")}

        (str/blank? text)
        {:toast (tell "info" "This block has no text" nil)}

        :else
        (let [toast-id (str "rewriting-" uid)]
          {:db    (update db ::going-on (fnil conj #{}) uid)
           :toast (clj->js {:id toast-id :status "loading" :title (titles kind)})
           :api   {:method     :post
                   :path       "/rewrites"
                   :body       {:kind kind :text text}
                   :on-success [::rewritten kind uid text toast-id]
                   :on-failure [::failed uid toast-id]}})))))


(defn- done
  [db uid]
  (let [others (disj (::going-on db) uid)]
    (if (seq others)
      (assoc db ::going-on others)
      (dissoc db ::going-on))))


(rf/reg-event-fx
  ::out-of-reach
  (fn [{:keys [db]} [_ uid toast-id]]
    {:db        (done db uid)
     ::dismiss! toast-id}))


(rf/reg-event-fx
  ::rewritten
  ;; The user can be on another page by now, and the block out of the browser's graph.
  [(when-here/needs (fn [_ [_ _ uid]] [[:block uid]])
                    (fn [[_ _ uid _ toast-id]] [[::out-of-reach uid toast-id]]))]
  (fn [{:keys [db]} [_ kind uid text toast-id {new-text :text}]]
    (merge {:db        (done db uid)
            ::dismiss! toast-id}
           (cond
             (not (untouched? uid text))
             {:toast (tell "info" "The block changed meanwhile" "It stays as it is.")}

             (= (str/trim text) new-text)
             {:toast (tell "success" "Nothing to change" nil)}

             :else
             {:dispatch [:resolve-transact-forward
                         (common-events/build-atomic-event
                           (if (= "summary" kind)
                             (summary-op @db/dsdb uid text new-text)
                             (graph-ops/build-block-save-op @db/dsdb uid new-text)))]}))))


(rf/reg-event-fx
  ::failed
  (fn [{:keys [db]} [_ uid toast-id {:keys [body]}]]
    {:db        (done db uid)
     ::dismiss! toast-id
     :toast     (tell "error" "The text stays as it is" (or (:detail body) "The server did not answer."))}))


(defn- rewrite!
  [kind uid]
  ;; What is typed and not saved counts too.
  (editor/save-typed!)
  (rf/dispatch [::rewrite kind (embeds/own-uid uid)]))


(defn enabled?
  "Checks whether the server has a language model. Takes the app state. Without it, a
  view that calls this updates when the answer changes."
  ([] @(rf/subscribe [::enabled?]))
  ([db] (session/can? db :text-cleanup)))


(rf/reg-sub ::enabled? (fn [db _] (enabled? db)))


(defn clean-up!
  "Corrects the text of the block `uid` and keeps its words. Changes nothing while
  the block is being written again."
  [uid]
  (rewrite! "cleanUp" uid))


(defn summarize!
  "Makes a summary the text of the block `uid`, and puts the full text in a new first
  block under it. Changes nothing while the block is being written again."
  [uid]
  (rewrite! "summary" uid))


(def ^:private command
  "What the \"/\" menu offers: to clean up or to summarize the block."
  {:id      ::rewrite
   :after   "Attachment"
   :entries (fn [db]
              (when (enabled? db)
                [{:caption "Clean up" :icon CleanUpIcon}
                 {:caption "Summarize" :icon SummarizeIcon}]))
   :run!    (fn [{:keys [uid]} caption]
              ((if (= "Summarize" caption) summarize! clean-up!) uid))})


(editor/add-command! command)


;; The menu of a block

(defn- menu-entry
  "The entries that rewrite the text of the block `uid`, or nil. A query has no text of
  its own."
  [{:keys [uid several?]}]
  (when (and (enabled?) (not several?) (not (queries/query? uid)))
    [:<>
     [:> MenuItem {:value   "clean-up"
                   :onClick #(clean-up! uid)}
      [:> CleanUpIcon]
      "Clean up"]
     [:> MenuItem {:value   "summarize"
                   :onClick #(summarize! uid)}
      [:> SummarizeIcon]
      "Summarize"]]))


(outline/add-menu-items!
  {:id    ::rewriting
   :items menu-entry})
