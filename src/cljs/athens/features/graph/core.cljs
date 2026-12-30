(ns athens.features.graph.core
  "Reading the graph in the browser.

  A view that asks a question here updates when the answer changes. Other code
  gets the answer as it is at that moment.

  The answers are maps with the keys of the graph:

  - `:block/uid` identifies a block or a page. `:db/id` is its number in the
    browser.
  - `:block/string` is the text of a block, and `:node/title` the title of a
    page.
  - `:block/open` says whether the block is open.
  - `:block/properties` is a map from the name of each property to its block. That
    block has its own properties, and its children with all that is below them.
  - `:block/key` is on a property, and has the page it is named after, with its
    `:node/title`.
  - `:block/children` is a vector of the blocks inside.
  - `:block/create` and `:block/edits` say when, as `:event/time` with
    `:time/ts` in milliseconds since 1970. `:block/create` says who, as
    `:event/auth` with `:presence/id`.

  A grouped answer is a sequence of `[title blocks]`, one for each page that
  has some of the blocks. Do not rely on the order of the pages or of the blocks.
  Each block has its uid, its text, whether it is open, and its `:block/parents`, from
  the page down. Of each child it has only the `:block/uid`, and of each property also the
  `:block/key`. The answer is nil when there are no blocks.

  A view that shows a grouped answer updates when a block joins or leaves it.
  Other changes, such as a new page title, show the next time the view draws.

  The browser can have a part of the graph: all pages, and some of the blocks. Then an
  answer has what is here, and what is missing is asked of the server. The view updates
  when that comes. `loading?` tells such an answer from one that is complete."
  (:require
    [athens.common-db                  :as common-db]
    [athens.db                         :as db]
    [athens.features.graph.impl.groups :as groups]
    [athens.features.graph.impl.parts  :as parts]
    [athens.lib.text.core              :as text]
    [clojure.string                    :as string]
    [datascript.core                   :as d]
    [reagent.core                      :as r]))


(defonce ^:private changes (r/atom 0))


(defonce ^:private known (r/atom parts/none))


;; What the server is asked for: a function that gets a question and says whether it can
;; be sent now, and the questions that wait for it.
(defonce ^:private send-question! (atom (constantly false)))
(defonce ^:private wanted (atom #{}))


;; Of each `when-here!` that still waits, its reads and what to call.
(defonce ^:private waiting (atom []))


(defn- ask-for-wanted!
  []
  (let [[questions] (reset-vals! wanted #{})]
    (doseq [question questions
            :when    (and (not (parts/asked? @known question)) (@send-question! question))]
      (swap! known parts/ask question))))


(defn- when-idle!
  [f]
  (if (exists? js/requestIdleCallback)
    (js/requestIdleCallback f #js {:timeout 2000})
    (js/setTimeout f 500)))


(defn- want!
  "Asks the server, but not while a view is drawn."
  [question]
  (when (empty? (first (swap-vals! wanted conj question)))
    (js/setTimeout ask-for-wanted! 0)))


(defn- read-graph
  "Returns `(f database arg...)`. Every read of the graph by this library goes through
  this function. `question` and `args` say what is asked, such as `:links-to` and a
  uid. What is missing is asked of the server."
  [question f args]
  (some-> (parts/missing @known @db/dsdb question args) want!)
  (apply f @db/dsdb args))


(defn- followed
  [question f args]
  @changes
  (read-graph question f args))


(defn- ask
  "What `(f database arg...)` returns, as the answer to `question`. A view that calls
  this updates when that changes."
  [question f & args]
  @(r/track followed question f args))


;; A graph that is not all here

(defn- all-missing
  [reads]
  (distinct (mapcat #(parts/all-missing @known @db/dsdb %) reads)))


(defn all-here?
  "Checks whether the whole answer to each of these reads is here. A read is a vector with
  the name of a function of this library as a keyword and its arguments, such as
  `[:page \"Trip\"]`, or one of these:

  - `[:tree uid]` is a block or page with all under it.
  - `[:around uid]` is all that changes when a block or page is deleted: what is under it,
    the properties with its name, and each text that names one of those. An edit
    that is made without that cannot be undone as a whole.
  - `[:renamed uid]` is all that changes when a page gets another name."
  [reads]
  (empty? (all-missing reads)))


(defn- give-up!
  "Calls `else` of each one that waits."
  []
  (let [[those] (reset-vals! waiting [])]
    (run! #((:else %)) those)))


(defn when-here!
  "Asks the server for what is missing of these reads, see `all-here?`, and then calls
  `then`. Calls `else` when there is no connection. Calls `then` at once when all is here."
  [reads then else]
  (let [questions (all-missing reads)]
    (if (empty? questions)
      (then)
      (do (swap! waiting conj {:reads reads :questions (set questions) :then then :else else})
          (doseq [question questions
                  :when    (not (parts/asked? @known question))]
            (if (@send-question! question)
              (swap! known parts/ask question)
              (give-up!)))))))


(defn- look-again!
  "For when the answer to a question came: one that waits for no other may have it all now,
  or can ask for more. To look is slow when it reads much, so not after each answer."
  [question]
  (let [came            (fn [those] (mapv #(update % :questions disj question) those))
        [before]        (swap-vals! waiting #(filterv (comp seq :questions) (came %)))
        ready           (remove (comp seq :questions) (came before))]
    (run! (fn [{:keys [reads then else]}] (when-here! reads then else)) ready)))


;; Following the graph

(defn follow!
  "Lets views update at each change of the graph. Views that call this library update
  at once with everything that changed since `pause!`."
  []
  (d/listen! db/dsdb ::changes (fn [_] (swap! changes inc)))
  ;; A graph that is replaced as a whole tells no listener.
  (swap! changes inc))


(defn pause!
  "Stops views from updating when the graph changes, such as while a large graph
  loads. `follow!` ends the pause."
  []
  (d/unlisten! db/dsdb ::changes))


(follow!)


;; A part of the graph

(defn- loading*
  [question args]
  @changes
  (some? (parts/missing @known @db/dsdb question args)))


(defn loading?
  "Checks whether something is still missing in an answer. `question` is the name of a
  function of this library as a keyword, such as `:page`, and `args` are its arguments. A
  view that calls this updates when that changes."
  [question & args]
  @(r/track loading* question args))


(defn- neighbours*
  [uid]
  (parts/neighbours @known uid))


(defn load-neighbours!
  "Asks the server, once and when the browser has nothing else to do, for what is one link
  away from the page with this uid, so that it is here when a person goes there. Does
  nothing while something of the page itself is missing."
  [uid]
  (when (and uid
             (not (loading? :block uid))
             @(r/track neighbours* uid))
    (when-idle! #(some-> (neighbours* uid) want!))))


(defn on-missing!
  "Calls `f` with each question for the server, see `question` in
  `athens.common-events.schema`. `f` returns whether it could be sent. One that could not
  is asked again after `connected!`."
  [f]
  (reset! send-question! f))


(defn whole-page?
  "Checks whether all blocks right under the page with this uid are here, also when it has
  none. Then a new one on it belongs here too."
  [uid]
  (boolean (parts/whole? @known uid)))


(defn told!
  "Call this after what the server said went into the graph. `server-graph` is that without
  the own edits. `change` is what the server said, and `taken` is what went in. Both have
  `:put` and `:remove`, as in `athens.features.records.core`."
  [server-graph change taken]
  (swap! known parts/told server-graph change taken))


(defn answered!
  "Call this after the whole answer to a question went into the graph."
  [question]
  (swap! known parts/answered question)
  (look-again! question))


(defn refused!
  "Call this when the server refused to answer a question. What waits for an answer gives
  up."
  [question]
  (swap! known parts/refused question)
  (give-up!))


(defn connected!
  "Asks again for what is missing. Call this when there is a new connection: what was
  asked on another gets no answer. With `missed?`, changes were made that the server did not
  tell of, so earlier answers do not count either."
  [missed?]
  (swap! known (if missed? parts/none-answered parts/none-asked))
  ;; Views look again, also when nothing was asked before.
  (swap! changes inc))


(defn connection-lost!
  "What waits for an answer gets none."
  []
  (swap! known parts/none-asked)
  (give-up!))


(defn forget!
  "Forgets what is known of the graph of a server. Call this when that is another one."
  []
  (reset! known parts/none)
  (give-up!))


;; One block or page

(def ^:private properties-pattern
  '[{:block/_property-of [:block/uid :block/string :block/order :block/refs
                          {:block/key [:node/title]}
                          {:block/edits [{:event/time [:time/ts]
                                          :event/auth [:presence/id]}]}
                          {:block/children ...}
                          {:block/_property-of ...}]}])


(def ^:private page-pattern
  (into '[:db/id :block/uid :node/title :page/sidebar
          {:block/children [:block/uid :block/order]}]
        properties-pattern))


(def ^:private block-pattern
  (into '[:db/id :block/uid :block/string :block/open
          {:block/key [:node/title]}
          {:block/children [:block/uid :block/order]}
          {:block/create [{:event/time [:time/ts]}
                          {:event/auth [:presence/id]}]}
          {:block/edits [{:event/time [:time/ts]}]}]
        properties-pattern))


(defn- without-stored-properties
  "`:block/properties` has them by name."
  [entity]
  (cond-> (dissoc entity :block/_property-of)
    (:block/children entity)   (update :block/children (partial mapv without-stored-properties))
    (:block/properties entity) (update :block/properties update-vals without-stored-properties)))


(defn- in-order
  "The block or page with its children in order and its map of properties."
  [entity]
  (-> entity
      common-db/sort-block-children
      common-db/add-property-map
      without-stored-properties))


(defn- block*
  [database uid]
  (common-db/pull database block-pattern [:block/uid uid]))


(defn block
  "Returns the block with this uid: its text, whether it is open, its properties, who
  created it, when it was created and edited, and its children in order, each with its
  `:block/uid`. A property also has its `:block/key`. Returns nil when there is none. The uid of a page gives the page without its title."
  [uid]
  (in-order (ask :block block* uid)))


(defn- subtree*
  [database uid]
  (common-db/pull database '[:block/uid :block/string :block/order {:block/children ...}] [:block/uid uid]))


(defn subtree
  "Returns the block with this uid with all that is inside it. Each block has its uid,
  its text and, when it has any, its `:block/children` in order.
  No block has its properties. Returns nil when there is none. The uid of a page
  gives the page without its title."
  [uid]
  (common-db/sort-block-children (ask :subtree subtree* uid)))


(defn- page*
  [database title]
  (common-db/pull database page-pattern [:node/title title]))


(defn page
  "Returns the page with this title: its title, its properties, its place among the
  shortcuts (`:page/sidebar`), and its children in order, each with its `:block/uid`.
  Returns nil when there is none."
  [title]
  (in-order (ask :page page* title)))


(defn- heading*
  [database uid]
  (common-db/pull database '[:db/id :block/uid :block/string :node/title] [:block/uid uid]))


(defn heading
  "Returns the block or page with this uid. It has the uid and the text or title,
  but no properties or children. Returns nil when there is none."
  [uid]
  (ask :heading heading* uid))


(defn- page-uid*
  [database title]
  (:block/uid (common-db/pull database [:block/uid] [:node/title title])))


(defn page-uid
  "Returns the uid of the page with this title. Returns nil when there is none."
  [title]
  (ask :page-uid page-uid* title))


(defn- page-title*
  [database uid]
  (:node/title (d/entity database [:block/uid uid])))


(defn page-title
  "Returns the title of the page with this uid. Returns nil for a block, and when there
  is no such page."
  [uid]
  (ask :page-title page-title* uid))


(defn- block-type*
  [database uid]
  (->> (common-db/pull database '[{:block/_property-of [:block/string {:block/key [:node/title]}]}] [:block/uid uid])
       :block/_property-of
       (some (fn [property]
               (when (= ":entity/type" (-> property :block/key :node/title))
                 (:block/string property))))))


(defn block-type
  "Returns the type of the block or page with this uid: the text of its `:entity/type`
  property. Returns nil when it has none."
  [uid]
  (ask :block-type block-type* uid))


(defn- path*
  [database uid]
  ;; Shaped here, so that a change to the block itself leaves views still.
  (some-> (common-db/pull database db/parents-pattern [:block/uid uid])
          db/shape-parent-query))


(defn path
  "Returns what the block with this uid is inside of, from the page down to its
  parent, as a vector. Each has its `:block/uid`, and its title or text. Returns an
  empty vector for a page, and when there is no such block."
  [uid]
  (or (ask :path path* uid) []))


(defn- siblings*
  [database uid properties?]
  (let [parent (common-db/get-parent-eid database [:block/uid uid])]
    (if properties?
      (common-db/outline-prop+children-uids database parent)
      (common-db/get-children-uids database parent))))


(defn siblings
  "Returns the uid of each block beside the block with this uid, in the order of the
  outline, as a vector. The block itself is one of them. With `properties?`, the properties
  come first, without those that the type of the parent shows elsewhere. Without it, no
  property is in the answer, also when the block itself is one. Returns an empty vector for a page, and when there is no such block."
  [uid properties?]
  (or (ask :siblings siblings* uid properties?) []))


;; What is there

(defn in-graph?
  "Checks whether a block or a page has this uid. Returns false for a nil uid."
  [uid]
  (ask :in-graph common-db/known? uid))


(defn- property-uid*
  [database uid property]
  (some (fn [candidate]
          (when (= property (-> candidate :block/key :node/title))
            (:block/uid candidate)))
        (:block/_property-of (d/entity database [:block/uid uid]))))


(defn property-uid
  "Returns the uid of a property. The property has exactly the name `property`, and is on
  the block or page with this uid. Returns nil when it has no such
  property, and when there is no such block or page."
  [uid property]
  (ask :property-uid property-uid* uid property))


(defn- breadcrumb*
  [database uid]
  (let [{:block/keys [key string]
         :keys       [node/title]} (d/entity database [:block/uid uid])
        property                   (:node/title key)]
    (or title
        (str (when property (str ": " property " - ")) string))))


(defn breadcrumb
  "Returns the text that a breadcrumb shows for the block or page with this uid: the
  title of a page, or the text of a block. The text of a property comes after
  `: name - `, with its name. Returns an empty string when there is no such block or
  page."
  [uid]
  (ask :breadcrumb breadcrumb* uid))


;; Search

(def ^:private most-matches 20)


(defn- pages-matching*
  [database text except]
  (let [literal (text/escape-regex text)
        found   (re-pattern (str "(?i)" literal))
        starts  (re-pattern (str "(?i)^" literal))
        word    (re-pattern (str "(?i)[\\s\"'(\\[{/.,:;_&+-]" literal))]
    (into []
          (comp (take most-matches)
                (map (fn [{id :e title :v}]
                       {:block/uid  (:block/uid (d/entity database id))
                        :node/title title})))
          (sort-by (fn [{title :v}]
                     [(cond (re-find starts title) 0 (re-find word title) 1 :else 2)
                      (count title)
                      title])
                   (filter (fn [{title :v}]
                             (and (not= except title)
                                  (re-find found title)))
                           (d/datoms database :aevt :node/title))))))


(defn pages-matching
  "Returns the pages that have `text` in their title, ignoring case, as a vector of
  `{:block/uid :node/title}`. It has the closest 20 at most, the closest first: titles
  that start with `text`, then those with a word that does, then the others, and of each
  the shorter ones first. Leaves out the page whose title is exactly
  `except`. Returns an empty vector when `text` is blank, and when no title has it."
  ([text]
   (pages-matching text nil))
  ([text except]
   (if (string/blank? text)
     []
     (ask :pages-matching pages-matching* text except))))


;; Lists

(defn- grouped
  "What `(f database arg...)` returns, grouped by page. Only the list of the blocks is
  followed, as reading all of them at each change of the graph is slow."
  [question f & args]
  (let [ids (apply ask question f args)]
    (read-graph question (fn [database & _] (groups/by-page database ids)) args)))


(defn- pointing-at
  "The ids of the blocks that point at `uid` through `attribute`."
  [database attribute uid]
  (mapv :db/id (get (common-db/pull database [attribute] [:block/uid uid]) attribute)))


(defn- links-to*
  [database uid]
  (pointing-at database :block/_refs uid))


(defn links-to
  "Returns the blocks that link to the page or block with this uid, grouped by the
  page they are on. Returns nil when there are none."
  [uid]
  (grouped :links-to links-to* uid))


(defn- counted*
  [uid attribute counted]
  @changes
  (+ (if-some [e (common-db/e-by-av @db/dsdb :block/uid uid)]
       (count (d/datoms @db/dsdb :avet attribute e))
       0)
     (parts/not-here @known uid counted)))


(defn link-count
  "Returns how many blocks and pages link to the page or block with this uid. Counts those
  that are not here too, and does not ask for them. A view that calls this updates when
  that changes."
  [uid]
  @(r/track counted* uid :block/refs :link-count))


(defn- uses-of-property*
  [database uid]
  (pointing-at database :block/_key uid))


(defn uses-of-property
  "Returns the properties that are named after the page with this uid, grouped by the
  page they are on. Each is the block that holds the value. Returns nil when there
  are none."
  [uid]
  (grouped :uses-of-property uses-of-property* uid))


(defn use-count
  "Returns how many blocks and pages have the property that is named after the page with
  this uid. Is to `uses-of-property` what `link-count` is to `links-to`."
  [uid]
  @(r/track counted* uid :block/key :uses))


(defn- edited*
  [database from before also]
  (->> (concat (d/q '[:find [?b ...]
                      :in $ ?from ?before
                      :where
                      [?t :time/ts ?ts]
                      [(>= ?ts ?from)]
                      [(< ?ts ?before)]
                      [?e :event/time ?t]
                      [?b :block/edits ?e]
                      [?b :block/string _]]
                    database from before)
               (d/q '[:find [?b ...]
                      :in $ [?uid ...]
                      :where
                      [?b :block/uid ?uid]
                      [?b :block/string _]]
                    database also))
       distinct
       vec))


(defn edited-between
  "Returns the blocks that were edited from `from` until before `before`, grouped by
  the page they are on. Both are times in milliseconds since 1970. Returns nil when
  there are none.

  The graph in the browser has only the last edit of each block. Some blocks were
  edited in that time and then again later. The server knows them, and `also` is a
  list with the uid of each."
  [from before also]
  (grouped :edited-between edited* from before also))


(defn- shortcuts*
  [database]
  (d/q '[:find ?order ?title
         :where
         [?e :page/sidebar ?order]
         [?e :node/title ?title]]
       database))


(defn shortcuts
  "Returns the pinned pages as `[order title]` pairs, in order. Returns an empty list
  when no page is pinned."
  []
  (->> (ask :shortcuts shortcuts*)
       seq
       (sort-by first)))


(defn- titles*
  [database]
  (d/q '[:find [?title ...]
         :where [_ :node/title ?title]]
       database))


(defn titles
  "Returns the titles of all pages, sorted, as a vector."
  []
  (->> (ask :titles titles*)
       sort
       vec))


;; Properties

(defn- titles-with*
  [database property]
  (d/q '[:find [?title ...]
         :in $ ?key
         :where
         [?k :node/title ?key]
         [?eid :block/key ?k]
         [?eid :block/property-of ?page]
         [?page :node/title ?title]]
       database property))


(defn titles-with
  "Returns the titles of the pages that have the property `property`, sorted, as a
  vector. Returns an empty vector when no page has it."
  [property]
  (->> (ask :titles-with titles-with* property)
       sort
       vec))


(defn- holders*
  [database property value]
  (d/q '[:find [?uid ...]
         :in $ ?key ?value
         :where
         [?eid :block/key ?k]
         [?k :node/title ?key]
         [?eid :block/string ?value]
         [?eid :block/property-of ?parent]
         [?parent :block/uid ?uid]]
       database property value))


(defn blocks-with
  "Returns the blocks and pages that have the property `property` with exactly the
  text `value`, as a vector in no set order. Each is as `block` returns it. Returns
  an empty vector when there are none."
  [property value]
  (mapv block (ask :blocks-with holders* property value)))


(defn- values*
  [database property]
  (d/q '[:find [?v ...]
         :in $ ?key
         :where
         [?k :node/title ?key]
         [?eid :block/key ?k]
         [?eid :block/string ?v]]
       database property))


(defn values-of
  "Returns each text that the property `property` has somewhere in the graph, once, in
  no set order. Returns an empty collection when it is nowhere."
  [property]
  (ask :values-of values* property))


(defn has-property?
  "Checks whether the page with this title has the property `property`. Returns false
  when there is no such page, and for a nil title."
  [title property]
  (boolean (and title (ask :has-property common-db/has-property? title property))))
