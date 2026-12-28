(ns ^:no-doc athens.features.outline.impl.menu
  "The entries that other features add to the menu of a block.")


(defonce ^:private entries (atom {}))


(defn add!
  [{:keys [id] :as entry}]
  (swap! entries assoc id entry)
  nil)


(defn items
  "What the entries of `place`, `:open` or `:end`, draw for a block."
  [place context]
  ;; Realized here, so that what an entry reads is followed by who draws.
  (doall
    (for [{:keys [id items]} (->> (vals @entries)
                                  (filter #(= place (get % :place :end)))
                                  (sort-by (juxt #(get % :rank 0) (comp str :id))))]
      ^{:key (str id)} [:<> (items context)])))
