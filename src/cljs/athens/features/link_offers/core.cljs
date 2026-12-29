(ns athens.features.link-offers.core
  "Offers links for a new text, such as a dictated one: to the pages that it mentions, and
  to new pages for what else it names. The user picks the ones that are right.

  The server finds the pages. It suggests new ones when it has a language model for that,
  which can take seconds longer, so those join the others later. Nothing shows while it
  looks or when it finds none. When it could not look, a message says so and offers to try
  again. The text is in its block either way. A link shows the words that are in the text,
  whatever the title of the page is.

  `current` returns a map:

  - `:uid`: the block that has the text.
  - `:offers`: a map for each page, in the order of the text, the new pages last. `:title`
    is the page and `:said` the words that mention it. `:at` is where they were in the text
    of the block. `:new` tells whether the link would make the page. `:picked` tells
    whether the words become a link. At first that is so when they are a name of a page
    that is there, and not when they only mean something close."
  (:require
    ["/components/LinkOffers/placeOf" :refer [placeOf]]
    [athens.common-db        :as common-db]
    [athens.db               :as db]
    [athens.events.when-here :as when-here]
    [athens.features.session.core :as session]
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


(def ^:private paths
  "Where to ask for each kind of offer."
  {:mentions "/mentions"
   :pages    "/suggested-pages"})


(defn- ask
  "The effects that ask about the text of `current` for these kinds of offers, and the app
  state that waits for them."
  [db {:keys [id text] :as current} kinds]
  {:db (assoc db ::current (assoc current :waiting (set kinds) :failed #{}))
   :fx (for [kind kinds]
         [:api {:method     :post
                :path       (paths kind)
                :body       {:text text}
                :on-success [::found id kind]
                :on-failure [::failed id kind]}])})


(rf/reg-event-fx
  ::look
  (fn [{:keys [db]} [_ uid place text]]
    (if (or (str/blank? text) (< longest (count text)))
      {:db (dissoc db ::current)}
      (ask db
           {:id (random-uuid) :uid uid :place place :text text}
           (cond-> [:mentions]
             (session/can? db :page-suggestions) (conj :pages))))))


(rf/reg-event-fx
  ::look-again
  (fn [{:keys [db]} [_ id]]
    (let [{:keys [failed] :as current} (::current db)]
      (when (and (= id (:id current)) (seq failed))
        (ask db current failed)))))


(defn- apart?
  [a b]
  (or (<= (+ (:at a) (count (:said a))) (:at b))
      (<= (+ (:at b) (count (:said b))) (:at a))))


(defn- in-order
  "The offers without those for a new page on words that are, or were, offered for one that
  is there."
  [offers taken]
  (let [there (remove :new offers)]
    (into (vec there)
          (filter (fn [offer] (every? #(apart? offer %) (concat there taken))))
          (filter :new offers))))


(defn- put-current
  "Keeps `current` while it has offers or some can still come, also by trying again."
  [db {:keys [offers waiting failed] :as current}]
  (if (or (seq offers) (seq waiting) (seq failed))
    (assoc db ::current current)
    (dissoc db ::current)))


(defn- answered
  "The effects of `current` when an answer has come. One message is enough for all that
  failed, so it waits for the last answer. `detail` is what the server says about it."
  [db {:keys [id waiting failed detail] :as current}]
  (cond-> {:db (put-current db current)}
    (and (empty? waiting) (seq failed))
    (assoc :toast (tell "error"
                        (if (failed :mentions) "Couldn't look for pages to link" "Couldn't look for new pages")
                        :description (or detail "Athens does not answer.")
                        :action {:label "Try again" :onClick #(rf/dispatch [::look-again id])}))))


(rf/reg-event-fx
  ::failed
  (fn [{:keys [db]} [_ id kind {:keys [body]}]]
    (let [current (::current db)]
      (when (= id (:id current))
        (answered db (-> current
                         (update :waiting disj kind)
                         (update :failed conj kind)
                         (assoc :detail (:detail body))))))))


(rf/reg-event-fx
  ::found
  (fn [{:keys [db]} [_ id kind answer]]
    (let [{:keys [uid place text taken] :as current} (::current db)]
      (when (= id (:id current))
        (let [own    (:node/title (db/get-root-parent-page uid))
              offers (for [{:keys [title start end sure]} (get answer kind)
                           :when (not= own title)]
                       {:title  title
                        :said   (subs text start end)
                        :at     (+ place start)
                        :new    (= :pages kind)
                        :picked (boolean sure)})]
          (answered db (-> current
                           (update :waiting disj kind)
                           (update :offers #(in-order (concat % offers) taken)))))))))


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
    (let [{:keys [uid offers] :as current} (::current db)
          picked (filterv :picked offers)]
      (when (seq picked)
        ;; New pages can still come. The others have been decided.
        {:db     (put-current db (assoc current :offers [] :taken offers))
         ::link! {:uid uid :offers picked}}))))


(rf/reg-sub
  ::current
  (fn [db _]
    (let [{:keys [offers] :as current} (::current db)]
      (when (seq offers)
        (select-keys current [:uid :offers])))))


(defn look-for!
  "Looks for pages for `text`, which has just been put into the block `uid` at `place`. The
  offers for an earlier text go away."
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
