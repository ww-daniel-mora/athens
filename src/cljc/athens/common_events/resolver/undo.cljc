(ns athens.common-events.resolver.undo
  "Undoing an edit, whatever it was. One rule: each thing that the edit changed is put
  back when it still is as the edit left it. What someone changed since stays.

  `before` is the graph that the edit changed, `left` the one that it made, and `now`
  the one in which it is undone. A block or page is the same one when it has the same
  uid. A page that is there under the title of one that is gone is another page: links go
  to it and blocks can be put into it, but it is not taken away or renamed."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic]
    [athens.common-events.graph.composite :as composite]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.common-events.resolver.order  :as order]
    [athens.lib.links.core                :as links]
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


(defn- uses
  "What uses a block or page, each as `[:link uid]` for a text that links to it, or
  `[:name uid]` for the value of the property that it is. One can do both."
  [db uid]
  (let [{:block/keys [_refs _key]} (thing db uid)]
    (into #{} cat [(map #(vector :link (:block/uid %)) _refs)
                   (map #(vector :name (:block/uid %)) _key)])))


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


;; What it takes to undo in a part of the graph

(defn reads-to-make
  "What has to be here before an event is applied to `db`, each as a read as for
  `athens.features.graph.core/when-here!`: all that the event changes. Without that it
  cannot be undone as a whole."
  [db event]
  (let [page-uid #(common-db/get-page-uid db %)]
    (into []
          (comp (mapcat (fn [{:op/keys [type args]}]
                          (case type
                            :block/remove [[:around (:block/uid args)]]
                            :page/remove  [[:around (page-uid (:page/title args))]]
                            :page/rename  [[:renamed (page-uid (:page/title args))]]
                            ;; What has a property of both names keeps one of them.
                            :page/merge   [[:around (page-uid (:page/title args))]
                                           [:block (page-uid (-> args :target :page/title))]]
                            ;; Many can move from one place.
                            :block/move   [[:block (:block/uid (common-db/get-parent db [:block/uid (:block/uid args)]))]]
                            nil)))
                (filter second)
                (distinct))
          (graph-ops/extract-atomics (:event/op event)))))


(defn reads-to-undo
  "What has to be here to undo `event`, which changed the graph `before`. Each is a read as
  for `athens.features.graph.core/when-here!`: of what the edit changed, of what those
  texts name, and of all in what the edit took something from. Without that, what is only
  not here looks like something that is gone, or that someone changed."
  [before event]
  (let [{left :db :keys [tx-data]} (atomic-resolver/apply-event before event)
        changed (changed-uids before left tx-data)
        uid-of  (fn [e] (:block/uid (d/entity before e)))
        from    (into #{}
                      (keep (fn [{:keys [e a v added]}]
                              (when-not added
                                (case a
                                  :block/children    (uid-of e)
                                  :block/property-of (uid-of v)
                                  nil))))
                      tx-data)
        named   (for [db [before left], uid changed, ref (:block/refs (thing db uid))]
                  (:block/uid ref))]
    (concat (map #(vector :block %) (sort from))
            (map #(vector :heading %) (sort (remove from (into changed named)))))))


;; What the edit did and is still so

(defn- find-page
  "The page that has the place of a page of the edit now: that itself, or the one with its
  title."
  [{:keys [now before left]} uid]
  (or (let [page (thing now uid)] (when (:node/title page) page))
      (some #(d/entity now [:node/title %])
            (keep #(:node/title (thing % uid)) [left before]))))


(defn- page?
  [{:keys [now before left]} uid]
  (some? (some #(:node/title (thing % uid)) [before left now])))


(defn- stand-in
  "The uid of what has the place of a block or page of the edit now, or nil."
  [{:keys [now] :as edit} uid]
  (:block/uid (if (page? edit uid) (find-page edit uid) (thing now uid))))


(defn- still-there?
  "Whether a block is where the edit left it."
  [{:keys [now left] :as edit} uid]
  (when-some [[parent slot] (place left uid)]
    (= (place now uid)
       [(stand-in edit parent) (if (= :child slot) slot (stand-in edit slot))])))


(defn- text-now
  "The text that a block had in `db`, with the names that its pages have now. A link to
  something that is gone is plain text, as in the texts that linked to it when it went."
  [{:keys [now made] :as edit} db uid]
  (let [gone?   (fn [uid] (not (or (made uid) (stand-in edit uid))))
        text-of (fn [{:block/keys [string refs]}]
                  (let [pages     (filter :node/title refs)
                        ;; Longest first, as a title can have the mention of another page in it.
                        unlinked  (->> (filter #(gone? (:block/uid %)) pages)
                                       (map :node/title)
                                       (sort-by (juxt (comp - count) identity)))
                        new-names (into {}
                                        (for [{:keys [block/uid node/title]} pages
                                              :let  [name (:node/title (thing now uid))]
                                              :when (and name (not= title name))]
                                          [title name]))]
                    (links/rename-pages (reduce links/unlink string unlinked) new-names)))]
    (when (:block/string (thing db uid))
      (common-db/text-without db gone? text-of uid))))


(defn- still-says?
  "Whether a block has the text that the edit left in it."
  [{:keys [now left] :as edit} uid]
  (= (:block/string (thing now uid)) (text-now edit left uid)))


(defn- still-made?
  "Whether a block or page that the edit made is as it made it. To fold a block is not to
  change it."
  [{:keys [now left] :as edit} uid]
  (if (page? edit uid)
    (let [was (thing left uid)
          is  (thing now uid)]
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
  (or (contains? made uid) (some? (stand-in edit uid))))


(defn- same-spot?
  "Whether the place `is` in the graph now, or one that a step made, is `spot`."
  [edit is [parent slot]]
  (or (= is [parent slot])
      (and (some? is)
           (= is [(stand-in edit parent) (if (= :child slot) slot (stand-in edit slot))]))))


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
                (some->> (stand-in edit parent) (under now)))))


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


(defn- page-op
  "The op that makes a page again or gives it back its name. Nil when it needs none, or
  when another page has the name now."
  [{:keys [now before left] :as edit} uid]
  (let [was (:node/title (thing before uid))
        is  (:node/title (thing left uid))]
    (cond
      (nil? was)
      nil

      (not (thing left uid))
      (when-not (find-page edit uid)
        (atomic/make-page-new-op was uid))

      (and is (not= was is) (= is (:node/title (thing now uid))) (not (d/entity now [:node/title was])))
      (atomic/make-page-rename-op is was))))


(defn- pages-named
  "The uids of what the title of page `uid` names. Not its links: it has none to a page
  that was made after it."
  [{:keys [before]} uid]
  (keep #(:block/uid (d/entity before %)) (common-db/string->lookup-refs (:node/title (thing before uid)))))


(defn- put-pages-back
  "Has to be first: it changes the graph, because a new name also changes texts. A title
  can name pages, and a link is made only to what is there, so those pages go first.
  A page can wait for its name, or never get it: what names that waits as long as
  others can go."
  [{:keys [before left changed] :as edit}]
  (let [todo  (into (sorted-set) (filter #(let [was (:node/title (thing before %))]
                                            (and was (not= was (:node/title (thing left %))))))
                    changed)
        named (into {} (map (juxt identity #(pages-named edit %))) todo)]
    (loop [edit edit, todo todo]
      (let [;; The first that can go and does not have to `wait?`. Looks no further.
            pick     (fn [wait?]
                       (some (fn [uid]
                               (when-not (wait? uid)
                                 (when-some [op (page-op edit uid)] [uid op])))
                             todo))
            [uid op] (or (pick (fn [uid] (some todo (named uid))))
                         (pick (fn [uid] (some #(and (todo %) (page-op edit %)) (named uid))))
                         (pick (constantly false)))]
        (if (nil? op)
          edit
          (recur (-> edit
                     (update :ops conj op)
                     (update :now #(:db (atomic-resolver/apply-event % (common-events/build-atomic-event op))))
                     (cond-> (= :page/new (:op/type op)) (update :made conj uid)))
                 (disj todo uid)))))))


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
                    :when (thing now uid)]
                {:uid  uid
                 :same (and (unchanged-now uid) (every? #(or (moved %) (still-there? edit %)) (above uid)))
                 :in   (remove moved (under now uid))
                 ;; Another text takes a link away, but not the name of a property.
                 :used (remove (fn [[kind uid]] (or (moved uid) (and (= :link kind) (rewritten uid)))) (uses now uid))
                 ;; They did so whatever the edit wrote.
                 :then (into #{} (filter (fn [[_ uid]] (and (thing before uid) (still-says? edit uid)))) (uses left uid))})]
    (loop [going (set (map :uid (filter :same facts)))]
      (let [stays (for [{:keys [uid in used then]} facts
                        :when (and (going uid)
                                   (not (and (every? going in)
                                             (every? #(or (going (second %)) (then %)) used))))]
                    uid)]
        (if (seq stays)
          (recur (reduce disj going stays))
          going)))))


(defn- removals
  [{:keys [now] :as edit} rewritten]
  (let [going (removable edit rewritten)
        name  #(:node/title (thing now %))]
    ;; A title that names something is longer, and changes when that goes. So it goes first.
    (for [uid   (sort-by (juxt (comp - count name) identity) going)
          :when (not (going (first (where edit uid))))]
      (if-some [title (name uid)]
        (atomic/make-page-remove-op title)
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
        added (into [] (comp (remove (set was)) (keep #(:node/title (thing now %)))) is)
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
                      put-pages-back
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
