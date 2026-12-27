(ns athens.common-events.resolver.undo
  "Undoing an edit, whatever it was. One rule: each thing that the edit changed is put
  back when it still is as the edit left it. What someone changed since stays.

  `before` is the graph that the edit changed, `left` the one that it made, and `now`
  the one in which it is undone. A page can have another uid now, when it was deleted
  and came back, so it is found by its title then."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.common-events.resolver.order  :as order]
    [datascript.core                      :as d]))


;; What is in a graph

(defn- thing
  [db uid]
  (d/entity db [:block/uid uid]))


(defn- place
  "Where a block is: the uid of what it is under, and `:child` or the uid of the page
  that is its name there. Nil for a page, and for what is not there."
  [db uid]
  (let [block (thing db uid)]
    (when-some [parent (some-> block common-db/child-of-or-property-of)]
      [(:block/uid parent) (or (:block/uid (:block/key block)) :child)])))


(defn- under
  "The uids of what is right under a block or page."
  [db uid]
  (let [{:block/keys [children _property-of]} (thing db uid)]
    (map :block/uid (concat children _property-of))))


(defn- used-by
  "The uids of what links to a block or page, and of the properties that it names."
  [db uid]
  (let [{:block/keys [_refs _key]} (thing db uid)]
    (into #{} (map :block/uid) (concat _refs _key))))


(defn- changed-uids
  "The uids of all that `tx-data` changed or moved."
  [before left tx-data]
  (into #{}
        (comp (mapcat (fn [{:keys [e a v]}]
                        (case a
                          (:block/children :block/property-of)                                         [e v]
                          (:block/uid :block/string :block/open :block/order :block/key :node/title) [e]
                          nil)))
              (distinct)
              (keep #(or (:block/uid (d/entity before %)) (:block/uid (d/entity left %)))))
        tx-data))


(defn- depths
  "How deep each of these blocks and pages is."
  [db uids]
  (reduce (fn [known uid]
            (let [path  (take-while #(and % (not (known %))) (iterate #(first (place db %)) uid))
                  above (first (place db (last path)))]
              (into known (map vector (reverse path) (iterate inc (inc (known above -1)))))))
          {}
          uids))


(defn- out-of-order
  "Those of `wanted` that have to be put somewhere else to get from the order `is` to
  the order `wanted`: as few as can be."
  [is wanted]
  (let [index (zipmap is (range))]
    (->> wanted
         (keep #(when-some [i (index %)] {:id % :index i}))
         order/longest-rising
         (map :id)
         (reduce disj (set wanted)))))


;; What the edit did and is still so

(defn- find-page
  "The entity that a page of the edit is now."
  [{:keys [now before left]} uid]
  (or (let [page (thing now uid)] (when (:node/title page) page))
      (some #(d/entity now [:node/title %])
            (keep #(:node/title (thing % uid)) [left before]))))


(defn- page?
  [{:keys [now before left]} uid]
  (some? (some #(:node/title (thing % uid)) [before left now])))


(defn- uid-now
  "The uid that a thing of the edit has now, or nil when it is not there."
  [{:keys [now] :as edit} uid]
  (:block/uid (if (page? edit uid) (find-page edit uid) (thing now uid))))


(defn- still-there?
  "Whether a block is where the edit left it."
  [{:keys [now left] :as edit} uid]
  (when-some [[parent slot] (place left uid)]
    (= (place now uid)
       [(uid-now edit parent) (if (= :child slot) slot (uid-now edit slot))])))


(defn- text-now
  "The text that a block had in `db`, with the names that its pages have now. The name of
  a page that someone took away is plain text, as it is in the other blocks."
  [{:keys [now made] :as edit} db uid]
  (when-some [text (:block/string (thing db uid))]
    (let [pages (filter :node/title (:block/refs (thing db uid)))
          found (group-by #(some? (or (made (:block/uid %)) (find-page edit (:block/uid %)))) pages)
          names (into {} (keep (fn [{:keys [block/uid node/title]}]
                                 (when-some [name (:node/title (thing now uid))]
                                   (when (not= title name) [title name]))))
                      (found true))]
      (common-db/rename-all-mentions (reduce common-db/unlink text (found false)) names))))


(defn- still-says?
  "Whether a block has the text that the edit left in it."
  [{:keys [now left] :as edit} uid]
  (= (:block/string (thing now uid)) (text-now edit left uid)))


(defn- still-made?
  "Whether a block or page that the edit made is as it made it. To fold a block is not to
  change it."
  [{:keys [left] :as edit} uid]
  (if (page? edit uid)
    (let [was (thing left uid)
          is  (find-page edit uid)]
      (and (= (:node/title was) (:node/title is))
           (= (some? (:page/sidebar was)) (some? (:page/sidebar is)))))
    (and (still-says? edit uid) (still-there? edit uid))))


;; Putting it back. Each step adds to `:ops`, and keeps in `:moved` where the blocks
;; that it put are: `[parent slot]`, with the uids of the edit.

(defn- where
  [{:keys [now moved]} uid]
  (or (moved uid) (place now uid)))


(defn- there?
  "Whether a block or page is there by now, with what the steps so far made."
  [{:keys [made] :as edit} uid]
  (or (contains? made uid) (some? (uid-now edit uid))))


(defn- same-spot?
  "Whether the place `is` in the graph now, or one that a step made, is `spot`."
  [edit is [parent slot]]
  (or (= is [parent slot])
      (and (some? is)
           (= is [(uid-now edit parent) (if (= :child slot) slot (uid-now edit slot))]))))


(defn- title
  "What a page of the edit is called now, or will be when it is made again."
  [{:keys [before left] :as edit} uid]
  (:node/title (or (find-page edit uid) (thing before uid) (thing left uid))))


(defn- position
  [edit parent relation]
  (assoc (if (page? edit parent) {:page/title (title edit parent)} {:block/uid parent})
         :relation relation))


(defn- put
  "Puts a block at a place, and makes it when it is not there."
  [edit uid spot position]
  (-> edit
      (update :ops conj ((if (there? edit uid) atomic/make-block-move-op atomic/make-block-new-op) uid position))
      (update :moved assoc uid spot)
      (cond-> (not (there? edit uid)) (update :made conj uid))))


(defn- inside?
  "Whether `uid` is `other` or somewhere in it."
  [edit uid other]
  (some #{other} (take-while some? (iterate #(first (where edit %)) uid))))


(defn- holder
  "The block that has the property `slot` of `parent`."
  [{:keys [now moved] :as edit} parent slot]
  (some (fn [uid] (when (same-spot? edit (where edit uid) [parent slot]) uid))
        (concat (keys (filter #(= [parent slot] (val %)) moved))
                (some->> (uid-now edit parent) (under now)))))


(defn- free-property
  "Moves what the edit gave a property away from there. Nil when someone else did."
  [{:keys [coming created] :as edit} parent slot]
  (if-some [uid (holder edit parent slot)]
    (when (or (coming uid) (created uid))
      (put edit uid [parent :child] (position edit parent :last)))
    edit))


(defn- page-with-the-rest
  "The page that most of what was on the page of `uid` is on now, as when someone merged
  it into another. Nil when there is nothing left of it."
  [{:keys [now before]} uid]
  (let [page-of (fn [db uid] (second (last (cons [:block/uid uid] (common-db/get-parent-eids db [:block/uid uid])))))
        on-page (tree-seq (constantly true) #(under before %) (page-of before uid))]
    (some->> (filter #(thing now %) on-page) (map #(page-of now %)) frequencies not-empty (apply max-key val) key)))


(defn- home-for
  "What there is to put something of `parent` into: that itself, or the nearest of what it
  was in."
  [{:keys [before] :as edit} parent]
  (or (when (there? edit parent) parent)
      (some #(when (there? edit %) %) (map second (common-db/get-parent-eids before [:block/uid parent])))
      (page-with-the-rest edit parent)))


(defn- put-back
  "Puts a block of `parent` back where it was, after those of `earlier` that are there. A
  deleted one always comes back, if only near its place."
  [{:keys [before] :as edit} parent earlier uid]
  (let [[_ slot] (place before uid)
        home     (home-for edit parent)
        anchor   (some #(when (same-spot? edit (where edit %) [parent :child]) %) earlier)
        near     (fn [home]
                   (cond-> edit
                     (not (there? edit uid)) (put uid [home :child] (position edit home :last))))]
    (cond
      (or (nil? home) (and (there? edit uid) (inside? edit home uid)))
      edit

      ;; Someone took away what it was in.
      (not= home parent)
      (near home)

      (= :child slot)
      (put edit uid [parent :child] (if anchor
                                      {:block/uid anchor :relation :after}
                                      (position edit parent :first)))

      :else
      (or (when (there? edit slot)
            (some-> (free-property edit parent slot)
                    (put uid [parent slot] (position edit parent {:page/title (title edit slot)}))))
          ;; Someone gave the property another value, or took its page away.
          (near parent)))))


(defn- rename-pages
  "Has to be first: it changes the graph, because a new name also changes texts."
  [{:keys [before left changed] :as edit}]
  (reduce (fn [{:keys [now] :as edit} uid]
            (let [was  (:node/title (thing before uid))
                  is   (:node/title (thing left uid))
                  page (when (and was is (not= was is)) (find-page edit uid))]
              (if (and page (= is (:node/title page)) (not (d/entity now [:node/title was])))
                (let [op (atomic/make-page-rename-op is was)]
                  (-> edit
                      (update :ops conj op)
                      (assoc :now (:db (atomic-resolver/apply-event now (common-events/build-atomic-event op))))))
                edit)))
          edit
          (sort changed)))


(defn- make-pages
  [{:keys [before left changed] :as edit}]
  (reduce (fn [edit uid]
            (let [name (:node/title (thing before uid))]
              (if (and name (not (thing left uid)) (not (find-page edit uid)))
                (-> edit
                    (update :ops conj (atomic/make-page-new-op name))
                    (update :made conj uid))
                edit)))
          edit
          (sort changed)))


(defn- put-blocks-back
  [{:keys [now before left changed] :as edit}]
  (let [parents (distinct (keep #(first (place before %)) changed))
        parents (sort-by (juxt (depths before parents) identity) parents)
        ;; By parent, the blocks that the edit moved from their place in it, or deleted.
        away    (into {}
                      (for [parent parents
                            :let   [children (common-db/get-children-uids before [:block/uid parent])
                                    ordered  (out-of-order (common-db/get-children-uids left [:block/uid parent]) children)]]
                        [parent (into #{}
                                      (filter (fn [uid]
                                                (if (thing left uid)
                                                  (and (or (ordered uid) (not= (place before uid) (place left uid)))
                                                       (still-there? edit uid))
                                                  (not (thing now uid)))))
                                      (under before parent))]))]
    (reduce (fn [edit parent]
              (let [children (common-db/get-children-uids before [:block/uid parent])
                    named    (sort (remove (set children) (away parent)))]
                (as-> edit edit
                      (reduce #(put-back %1 parent nil %2) edit named)
                      (loop [edit edit, earlier (), [uid & more] children]
                        (if uid
                          (recur (cond-> edit ((away parent) uid) (put-back parent earlier uid))
                                 (conj earlier uid)
                                 more)
                          edit)))))
            (assoc edit :coming (into #{} cat (vals away)))
            parents)))


(defn- texts
  "The texts to write again, by uid."
  [{:keys [now before left changed made unchanged-now] :as edit}]
  (into {}
        (for [uid   changed
              :let  [was (text-now edit before uid)
                     is  (text-now edit left uid)]
              :when (and was
                         (not= was (or (:block/string (thing now uid)) ""))
                         (or (made uid)
                             (and is (not= was is) (unchanged-now uid))))]
          [uid was])))


(defn- opens
  "The ops that open and close blocks again."
  [{:keys [now before left changed made]}]
  (for [uid   (sort changed)
        :let  [was (:block/open (thing before uid))
               is  (:block/open (thing left uid))]
        :when (if (made uid)
                (false? was)
                (and (some? was) (thing left uid) (not= was is) (= is (:block/open (thing now uid)))))]
    (atomic/make-block-open-op uid (not (false? was)))))


(defn- removable
  "Those of the blocks and pages that the edit made that can go. One stays when someone
  changed it or what it is in, when something else is in it, or when something else uses it."
  [{:keys [now before left created moved unchanged-now] :as edit} rewritten]
  (let [above (fn [uid]
                (take-while #(and (created %) (not (page? edit %)))
                            (rest (take-while some? (iterate #(first (place left %)) uid)))))
        facts (for [uid   created
                    :let  [is (uid-now edit uid)]
                    :when is]
                {:uid  uid
                 :is   is
                 :same (and (unchanged-now uid) (every? #(or (moved %) (still-there? edit %)) (above uid)))
                 :in   (remove moved (under now is))
                 :used (remove #(or (rewritten %) (moved %)) (used-by now is))
                 ;; They did so whatever the edit wrote.
                 :then (into #{} (filter #(and (thing before %) (still-says? edit %))) (used-by left uid))})]
    (loop [going (set (map :is (filter :same facts)))]
      (let [stays (for [{:keys [is in used then]} facts
                        :when (and (going is)
                                   (not (and (every? going in)
                                             (every? #(or (going %) (then %)) used))))]
                    is)]
        (if (seq stays)
          (recur (reduce disj going stays))
          going)))))


(defn- removals
  [{:keys [now] :as edit} rewritten]
  (let [going (removable edit rewritten)]
    (for [uid   (sort going)
          :when (not (going (first (where edit uid))))]
      (if-some [name (:node/title (thing now uid))]
        (atomic/make-page-remove-op name)
        (atomic/make-block-remove-op uid)))))


(defn- shortcut-uids
  [db]
  (map #(common-db/get-page-uid db %) (common-db/get-sidebar-titles db)))


(defn- shortcuts
  "The ops that make the shortcuts what they were."
  [{:keys [now before left] :as edit}]
  (let [was   (shortcut-uids before)
        is    (shortcut-uids left)
        away  (out-of-order is was)
        added (into [] (comp (remove (set was)) (keep #(uid-now edit %)) (map #(:node/title (thing now %)))) is)
        bar   (vec (common-db/get-sidebar-titles now))]
    (loop [ops (mapv atomic/make-shortcut-remove-op (filter (set bar) added))
           bar (vec (remove (set added) bar))
           earlier ()
           [uid & more] was]
      (if (nil? uid)
        ops
        (let [name   (title edit uid)
              here?  (some #{name} bar)
              anchor (some (set bar) earlier)
              wanted (if anchor
                       [anchor :after]
                       (some-> (first (remove #{name} bar)) (vector :before)))]
          (if (and (away uid) (there? edit uid) (= (some? here?) (some? (some #{uid} is))))
            (recur (cond-> ops
                     (not here?) (conj (atomic/make-shortcut-new-op name))
                     (and wanted (not (and (not here?) (= [(peek bar) :after] wanted))))
                     (conj (atomic/make-shortcut-move-op name {:page/title (first wanted) :relation (second wanted)})))
                   (let [others (vec (remove #{name} bar))
                         at     (if anchor (inc (.indexOf others anchor)) 0)]
                     (into (conj (subvec others 0 at) name) (subvec others at)))
                   (conj earlier name)
                   more)
            (recur ops bar (conj earlier name) more)))))))


(defn- undo-ops
  [now before {left :db :keys [tx-data]}]
  (let [changed   (changed-uids before left tx-data)
        edit      {:now     now
                   :before  before
                   :left    left
                   :changed changed
                   :created (into #{} (remove #(thing before %)) changed)
                   :coming  #{}
                   :made    #{}
                   :moved   {}
                   :ops     []}
        edit      (-> edit
                      ;; Before other names change the texts.
                      (assoc :unchanged-now (into #{}
                                                  (filter #((if (thing before %) still-says? still-made?) edit %))
                                                  changed))
                      rename-pages
                      make-pages
                      put-blocks-back)
        texts     (texts edit)]
    (concat (:ops edit)
            (opens edit)
            (removals edit (set (keys texts)))
            (for [[uid string] (sort texts)]
              (atomic/make-block-save-op uid string))
            (shortcuts edit))))


(defn undo?
  [event]
  (-> event :event/op :op/trigger :op/undo))


(defn build-undo-event
  "The event that undoes `event`, which changed the graph `before`, in the graph `now`.
  What others changed since stays, so it can do less, or nothing at all: see
  `nothing?`."
  [now before {:event/keys [id type] :as event}]
  (when-not (= :op/atomic type)
    (throw (ex-info "Cannot undo non-atomic event" event)))
  (->> (undo-ops now before (atomic-resolver/apply-event before event))
       (composite/make-consequence-op {:op/undo id})
       common-events/build-atomic-event))


(defn nothing?
  "Whether an event does nothing."
  [{:event/keys [op]}]
  (empty? (graph-ops/extract-atomics op)))
