(ns ^:no-doc athens.features.graph.impl.parts
  "What is missing in a part of the graph, for a client that does not have all of it.

  The server says with each block and page how much there is of it: how many blocks it
  holds, how many link to it, how many are the value of the property with its name. When
  the client has fewer, it asks. `parts` keeps those counts, and which questions are asked
  and answered, for the count that it was when they were asked: an own edit can take away
  what is still in the count, and that is no reason to ask again.

      {:told     {\"p1\" {:holds 5 :link-count 3 :uses 2}}
       :asked    {{:near \"b7\"} 1}
       :answered {{:near \"p1\"} 5}}"
  (:require
    [athens.common-db :as common-db]
    [datascript.core  :as d]))


(def none
  "Of a client that has the whole graph, or nothing."
  {:told {} :asked {} :answered {}})


(defn- uid-of
  [record]
  (or (:page/uid record) (:block/uid record)))


(defn- counts
  [{:block/keys [holds link-count] :page/keys [uses] :as record}]
  {:holds      (or holds (:page/holds record) 0)
   :link-count (or link-count (:page/link-count record) 0)
   :uses       (or uses 0)})


(defn- entity
  [db uid]
  (d/entity db [:block/uid uid]))


(defn- pointing-at
  "How many blocks point at the page or block `uid` through `attribute`."
  [db attribute uid]
  (count (d/datoms db :avet attribute (:db/id (entity db uid)))))


(defn- held
  [db uid]
  (+ (count (d/datoms db :eavt (:db/id (entity db uid)) :block/children))
     (pointing-at db :block/property-of uid)))


(defn- here?
  [db uid]
  (let [{:keys [block/string node/title]} (entity db uid)]
    (some? (or string title))))


(defn- of-property
  "The uid of the page that has the name of a property."
  [db property]
  (:block/uid (d/entity db [:node/title property])))


(defn- number-for
  "The count that an answer to the question goes with."
  [{:keys [told]} db {:keys [near links-to links-to-block property]}]
  (cond
    near           (get-in told [near :holds] 0)
    links-to       (get-in told [(:block/uid (d/entity db [:node/title links-to])) :link-count] 0)
    links-to-block (get-in told [links-to-block :link-count] 0)
    property       (get-in told [(of-property db property) :uses] 0)
    :else          0))


(defn- unless-answered
  [parts db question]
  (when-not (= (number-for parts db question) (get-in parts [:answered question]))
    question))


(defn- all-that-is-shown
  "The block or page, and what is in its properties: a view shows those with it."
  [db uid]
  (loop [found [uid], [uid & more] [uid], inside? false]
    (if (nil? uid)
      found
      (let [thing (entity db uid)
            below (map :block/uid (concat (:block/_property-of thing) (when inside? (:block/children thing))))]
        (recur (into found below) (concat more below) true)))))


(defn- what-is-under
  "Asks for all under a block or page when something of it is not here."
  [{:keys [told] :as parts} db uid]
  (when uid
    (if (here? db uid)
      (when-some [short (some #(when (< (held db %) (get-in told [% :holds] 0)) %) (all-that-is-shown db uid))]
        (unless-answered parts db {:near short}))
      (unless-answered parts db {:near uid}))))


(defn- what-points-at
  [{:keys [told] :as parts} db uid attribute counted question]
  (when (< (pointing-at db attribute uid) (get-in told [uid counted] 0))
    (unless-answered parts db question)))


(defn- uses
  [parts db property more]
  (when-some [uid (of-property db property)]
    (what-points-at parts db uid :block/key :uses (merge {:property property} more))))


(defn missing
  "What to ask the server, see `schema/question`, before a read of the graph has all of its
  answer. Nil when nothing is missing. `read` is the name of a function of `graph.core`,
  and `args` what it is called with."
  [{:keys [told] :as parts} db read args]
  (let [[a b] args]
    (when (seq told)
      (case read
        (:block :block-type) (what-is-under parts db a)
        (:page :has-property) (what-is-under parts db (:block/uid (d/entity db [:node/title a])))
        (:heading :path)     (when-not (here? db a) (unless-answered parts db {:near a}))
        :siblings            (what-is-under parts db (or (:block/uid (common-db/child-of-or-property-of (entity db a))) a))
        :links-to            (when (here? db a)
                               (what-points-at parts db a :block/refs :link-count
                                               (if-some [title (:node/title (entity db a))] {:links-to title} {:links-to-block a})))
        :uses-of-property    (when-some [title (:node/title (entity db a))] (uses parts db title nil))
        :blocks-with         (uses parts db a {:value b})
        :values-of           (uses parts db a nil)
        :edited-between      (unless-answered parts db {:edited-from a :edited-before b})
        nil))))


(defn- could-be-in?
  "Whether a question that was answered can have this record in its answer now."
  [db {:block/keys [uid property edited]} question]
  (let [{:keys [near edited-from edited-before]} question]
    (cond
      near                (= near uid)
      (:property question) (= property (of-property db (:property question)))
      edited-from         (let [{:keys [time]} edited] (and time (<= edited-from time) (< time edited-before))))))


(defn told
  "After a change, or a part that came: `change` is what the server said, and `taken` what
  of that went into the graph `db`. See `records/for-part`."
  [parts db change taken]
  (let [left-out (remove (into #{} (map uid-of) (:put taken)) (map uid-of (:put change)))
        left-out (filter (comp (set left-out) uid-of) (:put change))
        without  (fn [questions]
                   (into {} (remove (fn [[question _]] (some #(could-be-in? db % question) left-out))) questions))]
    (-> parts
        (update :told #(apply dissoc % (:remove taken)))
        (update :told into (map (juxt uid-of counts)) (:put taken))
        (update :asked without)
        (update :answered without))))


(defn asked?
  "Whether the answer to a question is on its way."
  [parts question]
  (contains? (:asked parts) question))


(defn ask
  "When a question is sent."
  [parts db question]
  (assoc-in parts [:asked question] (number-for parts db question)))


(defn answered
  "After the last part of an answer came. A question that a change could be about since it
  was asked is not answered, and is asked again."
  [{:keys [asked] :as parts} question]
  (cond-> (update parts :asked dissoc question)
    (contains? asked question) (assoc-in [:answered question] (asked question))))


(defn none-asked
  "When no answers will come any more."
  [parts]
  (assoc parts :asked {}))


(defn none-answered
  "When things changed that nobody told of."
  [parts]
  (assoc parts :asked {} :answered {}))
