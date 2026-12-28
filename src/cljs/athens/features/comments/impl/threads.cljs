(ns ^:no-doc athens.features.comments.impl.threads
  "Conversations as the graph has them: what is read of it, and the operations that
  change it."
  (:require
    [athens.common-db :as common-db]
    [athens.common-events.bfs :as bfs]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.graph.ops :as graph-ops]
    [athens.common.utils :as common.utils]
    [athens.db :as db]
    [athens.features.people.core :as people]
    [clojure.string :as str]))


;; The stored names. The server reads them to decide who may change what, and the
;; graph holds them, so they do not change.

(def PROP-THREADS     ":comment/threads")
(def PROP-ENTITY-TYPE ":entity/type")
(def PROP-MEMBERS     "athens/comment-thread/members")
(def PROP-SUBSCRIBERS "athens/comment-thread/subscribers")
(def PROP-EDITED      "athens/comment/edited")


(def PROP-RESOLVED
  "Whether the conversation is done with. A thread without this property is not
  resolved."
  "athens/comment-thread/resolved")


(def TYPE-COMMENT "[[athens/comment]]")
(def TYPE-THREAD  "[[athens/comment-thread]]")


;; Booleans are stored as the strings "true" and "false".

(defn- ->bool
  [s]
  (= s "true"))


(defn thread-child->comment
  [comment-block]
  (let [{:block/keys [uid string create properties]} comment-block]
    {:block/uid uid
     :string    string
     :author    (-> create :event/auth :presence/id)
     :author-uid (:event/user create)
     :time      (-> create :event/time :time/ts)
     :edited?   (boolean (get properties PROP-EDITED))}))


(defn mine?
  "Checks whether an account made a comment. A comment from before there were accounts
  has only a name."
  [{:user/keys [uid display-name]} {:keys [author author-uid]}]
  (if author-uid
    (= author-uid uid)
    (and (some? author) (= author display-name))))


(defn add-is-follow-up?
  [comments-data]
  (let [is-followups (for [i (range (count comments-data))]
                       (let [prev-item (nth comments-data (dec i) nil)
                             curr-item (nth comments-data i)
                             {prev-author :author prev-time :time} prev-item
                             {curr-author :author curr-time :time} curr-item
                             time-delta (- curr-time prev-time)
                             ;; hard-code to 30 minutes for now (* 1000 60 30)
                             greater-than-time-delta? (> time-delta 1800000)]
                         {:is-followup? (cond
                                          (zero? i) false
                                          greater-than-time-delta? false
                                          (and (= prev-author curr-author)
                                               (seq prev-author)
                                               (seq curr-author)) true
                                          :else false)}))]
    (mapv merge comments-data is-followups)))


(defn get-comments-in-thread
  [db thread-uid]
  (->> (common-db/get-block-document db [:block/uid thread-uid])
       :block/children
       (map thread-child->comment)
       add-is-follow-up?))


(defn thread-entity?
  [db uid]
  (and uid (= TYPE-THREAD (common-db/get-entity-type db [:block/uid uid]))))


(defn get-comment-threads
  "Returns the threads of the block `parent-block-uid`, in the order they were made.
  Handles two shapes. The `:comment/threads` property is a block that has the
  threads as children, or it is itself the one thread, with the comments as
  children. `resolve-thread-container-ops` changes the second shape into the
  first when a second thread is made."
  [db parent-block-uid]
  (let [container (get (common-db/get-block-property-document db [:block/uid parent-block-uid]) PROP-THREADS)]
    (cond
      (nil? container)                        []
      (thread-entity? db (:block/uid container)) [container]
      :else                                   (->> (:block/children container)
                                                   (filter #(thread-entity? db (:block/uid %)))))))


(defn thread-entity-map?
  [thread-block]
  (= TYPE-THREAD (-> thread-block :block/properties (get PROP-ENTITY-TYPE) :block/string)))


(defn threads-from-properties
  "Does what `get-comment-threads` does, for the `:block/properties` of a block as
  `athens.features.graph.core` gives them. A view that reads the threads this way
  follows them. The comments of a thread are read apart, with
  `get-comments-in-thread`, as these properties do not say who made a comment."
  [properties]
  (let [container (get properties PROP-THREADS)]
    (cond
      (nil? container)              []
      (thread-entity-map? container) [container]
      :else                         (->> (:block/children container)
                                         (filter thread-entity-map?)))))


(defn resolve-thread-container-ops
  "Returns `[container-uid ops]`: the block that a new thread of `parent-block-uid`
  goes under, and the operations that make it. Where the one thread is itself the
  `:comment/threads` property, the operations move it under a new block, which
  takes its place. Apply them, in order, before the operation that adds a thread."
  [db parent-block-uid]
  (let [[existing-uid path-ops] (graph-ops/build-path db parent-block-uid [PROP-THREADS])]
    (if (thread-entity? db existing-uid)
      (let [new-container-uid (common.utils/gen-block-uid)]
        [new-container-uid
         (into path-ops
               [(graph-ops/build-block-new-op db new-container-uid
                                              {:block/uid parent-block-uid :relation :last})
                (graph-ops/build-block-move-op db existing-uid
                                               {:block/uid new-container-uid :relation :first})
                (graph-ops/build-block-move-op db new-container-uid
                                               {:block/uid parent-block-uid :relation {:page/title PROP-THREADS}})])])
      [existing-uid path-ops])))


(defn new-comment
  [db thread-uid comment-string]
  (let [comment-uid (common.utils/gen-block-uid)]
    {:comment-uid comment-uid
     :comment-op  (->> (bfs/internal-representation->atomic-ops db
                                                                [#:block{:uid    comment-uid
                                                                         :string comment-string
                                                                         :properties
                                                                         {PROP-ENTITY-TYPE #:block{:string TYPE-COMMENT
                                                                                                   :uid    (common.utils/gen-block-uid)}}}]
                                                                {:block/uid thread-uid
                                                                 :relation  :last})
                       (composite/make-consequence-op {:op/type :new-comment}))}))


(defn new-thread
  [db thread-uid thread-name block-uid author]
  (let [members-prop-uid  (common.utils/gen-block-uid)
        subs-prop-uid     (common.utils/gen-block-uid)
        new-thread-op     (->> (bfs/internal-representation->atomic-ops db
                                                                        [#:block{:uid    thread-uid
                                                                                 :string thread-name
                                                                                 :properties
                                                                                 {PROP-ENTITY-TYPE #:block{:string TYPE-THREAD
                                                                                                           :uid    (common.utils/gen-block-uid)}
                                                                                  PROP-MEMBERS     #:block{:string   ""
                                                                                                           :uid      members-prop-uid
                                                                                                           :children [#:block{:string (people/link author)
                                                                                                                              :uid    (common.utils/gen-block-uid)}]}
                                                                                  PROP-SUBSCRIBERS #:block{:string   ""
                                                                                                           :uid      subs-prop-uid
                                                                                                           :children [#:block{:string (people/link author)
                                                                                                                              :uid    (common.utils/gen-block-uid)}]}}}]
                                                                        {:block/uid block-uid
                                                                         :relation  :last})
                               (composite/make-consequence-op {:op/type :new-thread}))]
    {:members-prop-uid     members-prop-uid
     :subscribers-prop-uid subs-prop-uid
     :new-thread-op        new-thread-op}))


(defn get-thread-property
  [db thread-uid property-name]
  (get (common-db/get-block-property-document db [:block/uid thread-uid]) property-name))


(defn user-in-thread-as?
  [db member-or-subscriber thread-uid userpage]
  (filter
    #(= userpage (:block/string %))
    (:block/children (get-thread-property db thread-uid member-or-subscriber))))


(defn add-new-member-or-subscriber-to-thread
  [db thread-uid property-name userpage]
  (let [thread-prop-uid   (:block/uid (get-thread-property db thread-uid property-name))]
    (bfs/internal-representation->atomic-ops db
                                             [#:block{:uid    (common.utils/gen-block-uid)
                                                      :string  userpage}]
                                             {:block/uid thread-prop-uid
                                              :relation  :last})))


(defn add-new-member-or-subscriber-to-prop-uid
  [db thread-prop-uid userpage]
  (bfs/internal-representation->atomic-ops db
                                           [#:block{:uid    (common.utils/gen-block-uid)
                                                    :string  userpage}]
                                           {:block/uid thread-prop-uid
                                            :relation  :last}))


(defn subscribed?
  "Checks whether `userpage`, such as `[[@Name]]`, subscribes to this thread."
  [db thread-uid userpage]
  (boolean (seq (user-in-thread-as? db PROP-SUBSCRIBERS thread-uid userpage))))


(defn unsubscribe-ops
  "Returns the operations that remove `userpage` from the subscribers of this
  thread. It stays a member."
  [db thread-uid userpage]
  (->> (user-in-thread-as? db PROP-SUBSCRIBERS thread-uid userpage)
       (keep #(graph-ops/build-block-remove-op db (:block/uid %)))
       vec))


(defn add-user-as-member-or-subscriber?
  [db thread-uid userpage]
  (let [user-member?       (user-in-thread-as? db PROP-MEMBERS thread-uid userpage)
        user-subscriber?   (user-in-thread-as? db PROP-SUBSCRIBERS thread-uid userpage)]
    (cond-> []
      (empty? user-member?)     (concat (add-new-member-or-subscriber-to-thread db thread-uid PROP-MEMBERS userpage))
      (empty? user-subscriber?) (concat (add-new-member-or-subscriber-to-thread db thread-uid PROP-SUBSCRIBERS userpage)))))


(defn thread->record
  "Returns what a thread holds beside its comments, as `{:uid :resolved? :members
  :subscribers}`. Takes a thread block from either way of reading the threads."
  [thread-block]
  (let [props   (:block/properties thread-block)
        strings (fn [k] (->> (get props k) :block/children (mapv :block/string)))]
    {:uid         (:block/uid thread-block)
     :resolved?   (->bool (-> props (get PROP-RESOLVED) :block/string))
     :members     (strings PROP-MEMBERS)
     :subscribers (strings PROP-SUBSCRIBERS)}))


(defn thread-resolved?
  "Does what `:resolved?` of `thread->record` does, for a uid."
  [db thread-uid]
  (->bool (:block/string (get-thread-property db thread-uid PROP-RESOLVED))))


(defn block-comment-summary
  "Returns what the mark on a block shows, from its `:block/properties`, or nil
  when the block has no threads. The people are the members of the threads, those
  of the newest thread first."
  [properties]
  (let [threads (threads-from-properties properties)]
    (when (seq threads)
      (let [records (mapv thread->record threads)]
        {:count        (reduce + (map #(count (:block/children %)) threads))
         :thread-count (count threads)
         ;; Members: these properties do not say who made a comment.
         :participants (->> (reverse records)
                            (mapcat :members)
                            (map #(or (people/name-in %) %))
                            (remove str/blank?)
                            distinct
                            vec)
         :unresolved?  (boolean (some (complement :resolved?) records))}))))


;; Notifications

(defn get-subscribers-for-notifying
  [db thread-uid]
  (map :block/string (:block/children (get-thread-property db thread-uid PROP-SUBSCRIBERS))))


(defn- mention-links
  "The links to the people that `text` names, without `author`."
  [app-db text author]
  (map people/link (people/mentioned app-db text author)))


(defn add-mentioned-users-as-member-and-subscriber
  "`db` is the graph, and `app-db` the state of the app, which has the accounts."
  [db app-db thread-members-uid thread-subs-uid comment-string thread-uid thread-exists? author]
  (if thread-exists?
    (mapcat
      #(add-user-as-member-or-subscriber? @db/dsdb thread-uid %)
      (mention-links app-db comment-string author))
    (mapcat
      #(concat []
               (add-new-member-or-subscriber-to-prop-uid db thread-members-uid %)
               (add-new-member-or-subscriber-to-prop-uid db thread-subs-uid %))
      (mention-links app-db comment-string author))))


(defn comment-notification-recipients
  "Returns the links to the people who hear about a new comment: the subscribers
  of the thread, those that the comment names, and for the first comment of a
  thread the author of the block. Each is there once, so each gets one
  notification."
  [db app-db thread-uid author comment-string block-author thread-exists?]
  (cond-> (set (concat (get-subscribers-for-notifying db thread-uid)
                       (mention-links app-db comment-string author)))
    (and (not thread-exists?)
         (not= author block-author))
    (conj (people/link block-author))))


(defn block-author
  [db uid]
  (-> (common-db/get-block-document db [:block/uid uid]) :block/create :event/auth :presence/id))
