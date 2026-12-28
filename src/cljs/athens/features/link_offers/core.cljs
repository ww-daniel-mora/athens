(ns athens.features.link-offers.core
  "Offers links to the pages that a new text mentions, such as a dictated one. The user
  picks the ones that are right.

  The server finds the pages. Nothing shows while it looks, when it finds none, or when it
  does not answer: the text is in its block either way. A link shows the words that are in
  the text, whatever the title of the page is.

  `current` returns a map:

  - `:uid`: the block that has the text.
  - `:offers`: a map for each page, in the order of the text. `:title` is the page and
    `:said` the words that mention it. `:at` is where they were in the text of the block.
    `:picked` tells whether they become a link. At first that is so when they are a name
    of the page, and not when they only mean something close."
  (:require
    ["/components/LinkOffers/placeOf" :refer [placeOf]]
    [athens.common-db        :as common-db]
    [athens.db               :as db]
    [athens.events.when-here :as when-here]
    [athens.lib.editor-elements.core  :as editor-elements]
    [athens.lib.links.core   :as links]
    [clojure.string          :as str]
    [re-frame.core           :as rf]))


(def ^:private longest
  "What the server takes."
  20000)


(defn- editor-of
  [uid]
  (or (editor-elements/editor uid) (editor-elements/embedded-editor uid)))


(defn- text-of
  "The text of the block as the user sees it, which can be one that is not saved yet."
  [uid]
  (or (some-> (editor-of uid) .-value)
      (common-db/get-block-string @db/dsdb uid)))


(defn- change!
  "Makes `changes` in the text of the block as one step to undo. Each is
  `[start end new-text]`, and no two overlap. The text must be there."
  [uid changes]
  (let [text    (text-of uid)
        changes (sort changes)
        start   (ffirst changes)
        end     (second (last changes))
        new     (->> (map (fn [[_ end new] [next-start]] (str new (when next-start (subs text end next-start))))
                          changes
                          (concat (rest changes) [nil]))
                     (apply str))]
    (if-let [editor (editor-of uid)]
      (editor-elements/replace! editor start end new)
      (db/transact-state-for-uid uid (str (subs text 0 start) new (subs text end)) :link-offers))))


(defn- tell
  [status title & {:as more}]
  (clj->js (merge {:status status :title title :duration 10000} more)))


(rf/reg-event-fx
  ::look
  (fn [{:keys [db]} [_ uid place text]]
    (let [id (random-uuid)]
      (if (or (str/blank? text) (< longest (count text)))
        {:db (dissoc db ::current)}
        {:db  (assoc db ::current {:id id :uid uid :place place :text text})
         :api {:method     :post
               :path       "/mentions"
               :body       {:text text}
               :on-success [::found id]
               :on-failure [::not-found id]}}))))


(rf/reg-event-db
  ::found
  (fn [db [_ id {:keys [mentions]}]]
    (let [{:keys [uid place text] :as current} (::current db)
          own    (:node/title (db/get-root-parent-page uid))
          offers (into []
                       (comp (remove #(= own (:title %)))
                             (map (fn [{:keys [title start end sure]}]
                                    {:title title :said (subs text start end) :at (+ place start) :picked sure})))
                       (when (= id (:id current)) mentions))]
      (cond
        (not= id (:id current)) db
        (seq offers)            (assoc-in db [::current :offers] offers)
        :else                   (dissoc db ::current)))))


(rf/reg-event-db
  ::not-found
  (fn [db [_ id]]
    (cond-> db (= id (:id (::current db))) (dissoc ::current))))


(rf/reg-event-db
  ::pick
  (fn [db [_ title picked?]]
    (cond-> db
      (::current db) (update-in [::current :offers] (partial mapv #(cond-> % (= title (:title %)) (assoc :picked picked?)))))))


(rf/reg-event-db ::close (fn [db _] (dissoc db ::current)))


(defn- found-in
  "The changes that put `to` in place of `from` for each of these pairs with the place near
  which it was. What is not there any more is left out."
  [text pairs]
  (first
    (reduce (fn [[changes free] [from to at]]
              ;; Covered with a character of the same length, so that no two get the same words.
              (let [start (placeOf free from at)
                    end   (+ start (count from))]
                (if (neg? start)
                  [changes free]
                  [(conj changes [start end to])
                   (str (subs free 0 start) (str/join (repeat (count from) "\u0000")) (subs free end))])))
            [[] text]
            pairs)))


(rf/reg-fx
  ::undo!
  (fn [{:keys [uid linked]}]
    ;; A link is not a place that `placeOf` finds, so this looks for it itself.
    (let [text    (or (text-of uid) "")
          changes (keep (fn [{:keys [said title]}]
                          (let [link  (links/named-page-link said title)
                                start (str/index-of text link)]
                            (when start [start (+ start (count link)) said])))
                        linked)]
      (if (seq changes)
        (change! uid changes)
        (rf/dispatch [::tell "info" "The links are not there any more"])))))


;; A press on the message ends the editing of the block, which saves it with an event that
;; dispatches another. Undoing with a second event too comes after that.
(rf/reg-event-fx ::undo (fn [_ [_ done]] {:dispatch [::undo-saved done]}))
(rf/reg-event-fx ::undo-saved (fn [_ [_ done]] {::undo! done}))
(rf/reg-event-fx ::tell (fn [_ [_ status title]] {:toast (tell status title)}))


(rf/reg-event-fx
  ::linked
  (fn [_ [_ uid linked]]
    {:toast (tell "success" (if (next linked) (str (count linked) " links added") "Link added")
                  :action {:label "Undo" :onClick #(rf/dispatch [::undo {:uid uid :linked linked}])})}))


(rf/reg-fx
  ::link!
  (fn [{:keys [uid offers]}]
    (let [link! (fn []
                  (when-some [text (text-of uid)]
                    (let [there   (filterv #(seq (found-in text [[(:said %) "" (:at %)]])) offers)
                          changes (found-in text (for [{:keys [said title at]} there]
                                                   [said (links/named-page-link said title) at]))]
                      (if (seq changes)
                        (do (change! uid changes)
                            (rf/dispatch [::linked uid there]))
                        (rf/dispatch [::tell "info" "Nothing linked: the text has changed"]))
                      true)))]
      ;; A block that is not in the graph can be one that is not here now.
      (when-not (link!)
        (when-here/do! [[:heading uid]]
                       #(when-not (link!)
                          (rf/dispatch [::tell "info" "Nothing linked: the block is gone"])))))))


(rf/reg-event-fx
  ::link
  (fn [{:keys [db]} _]
    (let [{:keys [uid offers]} (::current db)
          picked               (filterv :picked offers)]
      (when (seq picked)
        {:db     (dissoc db ::current)
         ::link! {:uid uid :offers picked}}))))


(rf/reg-sub
  ::current
  (fn [db _]
    (let [{:keys [offers] :as current} (::current db)]
      (when offers
        (select-keys current [:uid :offers])))))


(defn look-for!
  "Looks for pages that `text` mentions, which has just been put into the block `uid` at
  `place`. The offers for an earlier text go away."
  [uid place text]
  (rf/dispatch [::look uid place text]))


(defn current
  "Returns the offers, or nil when there are none. A view that calls this updates when the
  answer changes."
  []
  @(rf/subscribe [::current]))


(defn pick!
  "Says whether the words that mention the page `title` become a link."
  [title picked?]
  (rf/dispatch [::pick title picked?]))


(defn link!
  "Makes links of the picked words, as one step to undo, and closes the offers. A message
  says how many, and can undo them. Words that are not in the block any more stay as they
  are. Changes nothing when none are picked."
  []
  (rf/dispatch [::link]))


(defn close!
  "Drops the offers. The text stays as it is."
  []
  (rf/dispatch [::close]))


(defn in-card?
  "Checks whether `element` is in the card that shows the offers. A press there does not
  end the editing of a block."
  [element]
  (some? (.closest element ".link-offers")))
