(ns athens.features.right-sidebar.impl.model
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


(defn eid
  "Where in the graph to find what an item shows."
  [[kind value]]
  [(if (= :block kind) :block/uid :node/title) value])


(defn state
  "The sidebar that a user page's `properties` describe."
  [properties exists?]
  {:open?  (contains? properties OPEN)
   :width  (or (parse-double (get-in properties [WIDTH :block/string] "")) DEFAULT-WIDTH)
   :items  (->> (get-in properties [ITEMS :block/children])
                (sort-by :block/order)
                (map (fn [{:block/keys [uid string properties]}]
                       {:id        uid
                        :shows     [(keyword (get-in properties [ITEM-TYPE :block/string] "block")) string]
                        :expanded? (contains? properties ITEM-EXPANDED)}))
                (filterv #(exists? (eid (:shows %)))))})


(defn read-state
  [db user-page]
  (state (common-db/get-block-property-document db [:node/title user-page])
         #(common-db/block-exists? db %)))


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
  (let [page               [:node/title user-page]
        [items-uid to-items] (graph-ops/build-path db page [ITEMS])]
    (concat to-items
            (bfs/internal-representation->atomic-ops
              db
              [#:block{:string     value
                       :properties {ITEM-TYPE     #:block{:string (name kind)}
                                    ITEM-EXPANDED #:block{:string ""}}}]
              {:block/uid items-uid :relation :first})
            (switch-on db page OPEN))))


(defn remove-items
  "Takes out the items for which `remove?` is true."
  [db user-page remove?]
  (let [items (:items (read-state db user-page))
        gone  (filter remove? items)]
    (when (seq gone)
      (concat (map #(graph-ops/build-block-remove-op db (:id %)) gone)
              (when (= (count gone) (count items))
                (switch-off db [:node/title user-page] OPEN))))))


(defn replace-item
  [db user-page from [kind value]]
  (mapcat (fn [{:keys [id]}]
            (conj (vec (set-value db id ITEM-TYPE (name kind)))
                  (graph-ops/build-block-save-op db id value)))
          (filter #(= from (:shows %)) (:items (read-state db user-page)))))


(defn move-item
  [db id where other-id]
  [(graph-ops/build-block-move-op db id {:relation where :block/uid other-id})])


(defn toggle-item
  [db id]
  (or (switch-off db id ITEM-EXPANDED) (switch-on db id ITEM-EXPANDED)))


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
