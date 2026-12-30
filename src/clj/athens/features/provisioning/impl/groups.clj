(ns ^:no-doc athens.features.provisioning.impl.groups
  "The groups of a directory, and who is in each."
  (:require
    [athens.features.graph-access.core         :as graph-access]
    [athens.features.provisioning.impl.queries :as queries]
    [athens.features.provisioning.impl.refusal :as refusal]
    [athens.lib.sqlite.core                    :as sqlite]
    [next.jdbc                                 :as jdbc])
  (:import
    (java.time
      Instant)))


(defn- ->group
  [{:keys [group-uid external-id group-name created-at updated-at]} member-ids]
  {:id          group-uid
   :external-id external-id
   :name        group-name
   :member-ids  (vec member-ids)
   :created-at  created-at
   :updated-at  updated-at})


(defn all
  [store]
  (jdbc/with-transaction [tx (:datasource store)]
                         (let [members (group-by :group-uid (queries/members tx {}))]
                           (mapv #(->group % (map :user-uid (members (:group-uid %))))
                                 (queries/groups tx {})))))


(defn one
  [store group-uid]
  (let [db (sqlite/connectable store)]
    (some-> (queries/group db {:group_uid group-uid})
            (->group (map :user-uid (queries/members-of-group db {:group_uid group-uid}))))))


(defn- put-members!
  [tx group-uid member-ids]
  (queries/empty-group! tx {:group_uid group-uid})
  (doseq [user-uid member-ids]
    (when-not (sqlite/changed? (queries/insert-member! tx {:group_uid group-uid :user_uid user-uid}))
      (refusal/fail! :invalid (str "There is no person with the id " user-uid ".")))))


(defn- people-by-graph
  [tx group-names]
  (into {}
        (comp (mapcat #(graph-access/of-group tx %)) (map (juxt :graph/uid :graph/people)))
        group-names))


(defn- changing!
  "Calls `change!` with a transaction. Then tells each graph that the group opens who is in
  it now. `old-name` is nil for a new group, and `new-name` for one that goes away."
  [store {:keys [moved!]} old-name new-name change!]
  (let [[before now] (refusal/translated
                       (jdbc/with-transaction [tx (:datasource store)]
                                              (let [before (people-by-graph tx (distinct (remove nil? [old-name new-name])))]
                                                (change! tx)
                                                [before (people-by-graph tx [(or new-name old-name)])])))]
    (doseq [[graph people] now]
      (moved! graph (before graph) people))))


(defn add!
  [store tell {:keys [external-id member-ids] group-name :name}]
  (let [group-uid (str (random-uuid))]
    (changing! store tell nil group-name
               (fn [tx]
                 (queries/insert-group! tx {:group_uid   group-uid
                                            :external_id external-id
                                            :group_name  group-name
                                            :now         (str (Instant/now))})
                 (put-members! tx group-uid member-ids)))
    (one store group-uid)))


(defn replace!
  [store tell {:keys [id external-id member-ids] group-name :name}]
  (when-some [{old-name :name} (one store id)]
    (changing! store tell old-name group-name
               (fn [tx]
                 (when-not (= old-name group-name)
                   (graph-access/rename-group! tx old-name group-name))
                 (queries/update-group! tx {:group_uid   id
                                            :external_id external-id
                                            :group_name  group-name
                                            :now         (str (Instant/now))})
                 (put-members! tx id member-ids)))
    (one store id)))


(defn remove!
  [store tell group-uid]
  (when-some [{old-name :name} (one store group-uid)]
    (changing! store tell old-name nil #(queries/delete-group! % {:group_uid group-uid}))
    true))


;; For a directory that is read again and again

(defn- take-over!
  [store tell {:keys [external-id] :as group} by-external-id by-name present?]
  (let [same-name (get by-name (:name group))
        known     (or (get by-external-id external-id)
                      (when-not (present? (:external-id same-name))
                        same-name))
        said      (juxt :external-id :name (comp set :member-ids))]
    (cond
      (nil? known)                  (add! store tell group)
      (= (said group) (said known)) nil
      :else                         (replace! store tell (assoc group :id (:id known))))))


(defn follow!
  "Makes these the groups that the directory has. The `:member-ids` are uids of accounts.
  Returns the refusals, each with an `:external-id` and `:why`. Those that are gone go
  first, as another can have their name now. A new one with the name of one that is gone
  takes its place, so that nobody loses a graph in between."
  [store tell found]
  (let [here           (all store)
        present?       (into #{} (map :external-id) found)
        by-external-id (into {} (comp (filter :external-id) (map (juxt :external-id identity))) here)
        by-name        (into {} (map (juxt :name identity)) here)
        new-name?      (into #{} (comp (remove (comp by-external-id :external-id)) (map :name)) found)
        gone           (remove #(or (present? (:external-id %)) (new-name? (:name %))) here)]
    (into (refusal/each gone :external-id #(remove! store tell (:id %)))
          (refusal/each found :external-id #(take-over! store tell % by-external-id by-name present?)))))
