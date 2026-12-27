(ns ^:no-doc athens.features.right-sidebar.impl.model
  "How the sidebar is kept in the graph: as properties of the user's page.
  Reads the state out of them, and gives the operations that change it."
  (:require
    [athens.common-db               :as common-db]
    [athens.common-events.bfs       :as bfs]
    [athens.common-events.graph.ops :as graph-ops]))


(def ^:private OPEN "athens/right-sidebar/open?")
(def ^:private WIDTH "athens/right-sidebar/width")
(def ^:private ITEMS "athens/right-sidebar/items")
(def ^:private ITEM-TYPE "athens/right-sidebar/items/type")
(def ^:private ITEM-EXPANDED "athens/right-sidebar/items/open?")
(def ^:private DEFAULT-WIDTH 32)
(def ^:private KINDS #{:page :block :graph})
(def ^:private PLACES #{:before :after})


(defn eid
  "Where in the graph to find what an item shows."
  [[kind value]]
  [(if (= :block kind) :block/uid :node/title) value])


(defn- all-items
  "Every saved item from top to bottom, whether or not its target exists."
  [properties]
  (->> (get-in properties [ITEMS :block/children])
       (sort-by :block/order)
       (map (fn [{:block/keys [uid string properties]}]
              {:id        uid
               :shows     [(keyword (get-in properties [ITEM-TYPE :block/string] "block")) string]
               :expanded? (contains? properties ITEM-EXPANDED)}))))


(defn- listed?
  "Whether this can be shown: a graph can hold a kind that is not known here."
  [exists? {[kind _ :as shows] :shows}]
  (and (contains? KINDS kind)
       (exists? (eid shows))))


(defn state
  "The sidebar that a user page's `properties` describe."
  [properties exists?]
  {:open?  (contains? properties OPEN)
   :width  (or (parse-double (get-in properties [WIDTH :block/string] "")) DEFAULT-WIDTH)
   :saved  (count (all-items properties))
   :items  (filterv #(listed? exists? %) (all-items properties))})


(defn- saved-items
  [db user-page]
  (all-items (common-db/get-block-property-document db [:node/title user-page])))


(defn- item?
  [db user-page id]
  (some #(= id (:id %)) (saved-items db user-page)))


;; Operations. A property that stands for "yes" is there or it is not.

(defn- switch-on
  [db owner property]
  (when-not (graph-ops/get-path db owner [property])
    (let [[uid path-ops] (graph-ops/build-path db owner [property])]
      (conj path-ops (graph-ops/build-block-save-op db uid "")))))


(defn- switch-off
  [db owner property]
  (when-let [uid (graph-ops/get-path db owner [property])]
    [(graph-ops/build-block-remove-op db uid)]))


(defn- set-value
  [db owner property value]
  (let [[uid path-ops] (graph-ops/build-path db owner [property])]
    (conj path-ops (graph-ops/build-block-save-op db uid value))))


(defn open-item
  [db user-page [kind value]]
  (when (contains? KINDS kind)
    (let [page                 [:node/title user-page]
          [items-uid to-items] (graph-ops/build-path db page [ITEMS])]
      (concat to-items
              (bfs/internal-representation->atomic-ops
                db
                [#:block{:string     value
                         :properties {ITEM-TYPE     #:block{:string (name kind)}
                                      ITEM-EXPANDED #:block{:string ""}}}]
                {:block/uid items-uid :relation :first})
              (switch-on db page OPEN)))))


(defn remove-items
  "Takes out the items for which `remove?` is true, listed or not. Closes the
  sidebar when that leaves none listed."
  [db user-page remove?]
  (let [items  (saved-items db user-page)
        gone   (filter remove? items)
        listed (filter (fn [item] (listed? #(common-db/block-exists? db %) item)) items)]
    (when (seq gone)
      (concat (map #(graph-ops/build-block-remove-op db (:id %)) gone)
              (when (and (some remove? listed) (every? remove? listed))
                (switch-off db [:node/title user-page] OPEN))))))


(defn replace-item
  [db user-page from [kind value]]
  (when (contains? KINDS kind)
    (mapcat (fn [{:keys [id]}]
              (conj (vec (set-value db id ITEM-TYPE (name kind)))
                    (graph-ops/build-block-save-op db id value)))
            (filter #(= from (:shows %)) (saved-items db user-page)))))


(defn move-item
  [db user-page id where other-id]
  (when (and (contains? PLACES where)
             (not= id other-id)
             (item? db user-page id)
             (item? db user-page other-id))
    [(graph-ops/build-block-move-op db id {:relation where :block/uid other-id})]))


(defn toggle-item
  [db user-page id]
  (when (item? db user-page id)
    (or (switch-off db id ITEM-EXPANDED) (switch-on db id ITEM-EXPANDED))))


(defn toggle
  [db user-page]
  (let [page [:node/title user-page]]
    (or (switch-off db page OPEN) (switch-on db page OPEN))))


(defn clear
  [db user-page]
  (let [page [:node/title user-page]]
    (concat (switch-off db page ITEMS) (switch-off db page OPEN))))


(defn set-width
  [db user-page percent]
  (set-value db [:node/title user-page] WIDTH (str percent)))
