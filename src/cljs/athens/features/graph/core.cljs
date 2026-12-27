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
  Other changes, such as a new page title, show the next time the view draws."
  (:require
    [athens.common-db                  :as common-db]
    [athens.db                         :as db]
    [athens.features.graph.impl.groups :as groups]
    [athens.lib.text.core              :as text]
    [clojure.string                    :as string]
    [datascript.core                   :as d]
    [reagent.core                      :as r]))


(defonce ^:private changes (r/atom 0))


(defn- read-graph
  "Returns `(f database arg...)`. Every read of the graph by this library goes through
  this function. `question` and `args` say what is asked, such as `:links-to` and a
  uid."
  [_question f args]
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
  (into '[:db/id :block/uid :block/string :block/open :block/_refs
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
  `:block/uid`. A property also has its `:block/key`. `:block/_refs` has the `:db/id` of
  each block that links to it. Returns nil when there is none. The uid of a page gives the page without its title."
  [uid]
  (in-order (ask :block block* uid)))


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

(defn- in-graph*
  [database uid]
  (boolean (d/entity database [:block/uid uid])))


(defn in-graph?
  "Checks whether a block or a page has this uid. Returns false for a nil uid."
  [uid]
  (ask :in-graph in-graph* uid))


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
  (let [pattern (re-pattern (str "(?i)" (text/escape-regex text)))]
    (into []
          (comp (filter (fn [{title :v}]
                          (and (not= except title)
                               (re-find pattern title))))
                (take most-matches)
                (map (fn [{id :e title :v}]
                       {:block/uid  (:block/uid (d/entity database id))
                        :node/title title})))
          ;; The titles as they are stored: nothing is read beyond the last match.
          (d/datoms database :aevt :node/title))))


(defn pages-matching
  "Returns the pages that have `text` in their title, ignoring case, as a vector of
  `{:block/uid :node/title}`. It has 20 pages at most, in no set order. Do not rely on
  which ones it has when there are more. Leaves out the page whose title is exactly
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


(defn- uses-of-property*
  [database uid]
  (pointing-at database :block/_key uid))


(defn uses-of-property
  "Returns the properties that are named after the page with this uid, grouped by the
  page they are on. Each is the block that holds the value. Returns nil when there
  are none."
  [uid]
  (grouped :uses-of-property uses-of-property* uid))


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
