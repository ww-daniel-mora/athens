(ns athens.self-hosted.renaming
  "Gives a person another name. A graph finds a person's notifications, shortcuts and
  conversations by the page with their name, such as `@Ada`, so that page goes along."
  (:require
    [athens.common-db                       :as common-db]
    [athens.common-events                   :as common-events]
    [athens.common-events.graph.atomic      :as atomic]
    [athens.common-events.graph.composite   :as composite]
    [athens.common-events.graph.ops         :as graph-ops]
    [athens.features.graph-access.core      :as graph-access]
    [athens.lib.logging.core                :as log]
    [athens.self-hosted.directory           :as directory]
    [athens.self-hosted.web.datascript      :as web.datascript]
    [clojure.string                         :as str]))


(defn- page
  [person]
  (str "@" person))


(defn- merge-op
  "Merging drops a property that the other page has too. What is in it, such as the
  notifications, moves over first."
  [db from to]
  (let [properties #(:block/properties (common-db/get-page db [:node/title %]))
        kept       (properties to)
        moves      (for [[title property] (sort-by key (properties from))
                         :let  [uid (:block/uid (get kept title))]
                         :when uid
                         child (common-db/get-children-uids db [:block/uid (:block/uid property)])]
                     (atomic/make-block-move-op child {:block/uid uid :relation :last}))]
    (composite/make-consequence-op {:op/type :page/merge}
                                   (conj (vec moves) (atomic/make-page-merge-op from to)))))


(defn- move-page!
  "Two people can have one name, and then share its page. A page that someone else uses
  stays where it is, and nothing is added to one."
  [{:keys [datascript op-log]} {:user/keys [uid display-name]} new-name others]
  (let [db         @(:conn datascript)
        [from to]  (map page [display-name new-name])]
    (when (and (common-db/get-page-uid db from)
               (not-any? #{display-name new-name} (map :user/display-name others)))
      (let [op     (if (common-db/get-page-uid db to)
                     (merge-op db from to)
                     (graph-ops/build-page-rename-op db from to))
            answer (web.datascript/exec! datascript op-log (common-events/add-user-uid (common-events/build-atomic-event op) uid))]
        (when-not (= :accepted (:event/status answer))
          (log/warn "The page of a person with a new name was not renamed."))))))


(defn rename!
  "Gives `account` the name `new-name`, by calling `change-name!`, and returns what that
  returns. In each of the person's graphs, their page is renamed first. When there is a page
  with the new name already, the two become one. The page stays when someone else in the
  graph has the old or the new name. Then everyone there gets to see the new name.

  `parts-of` returns the started `:op-log` and `:datascript` of a graph, given its uid and
  its ledger, which is nil for the first graph.

  Throws `:fluree/unanswered` when a page cannot be renamed because Fluree does not answer.
  The name is not changed then. Calling this again does what is left."
  [store parts-of {:user/keys [uid display-name] :as account} new-name change-name!]
  (let [new-name (str/trim new-name)
        graphs   (mapv :graph/uid (graph-access/mine store uid))]
    (when-not (= display-name new-name)
      (doseq [graph graphs]
        (move-page! (parts-of graph (:ledger (graph-access/ledger store graph uid))) account new-name
                    (remove #(= uid (:user/uid %)) (graph-access/people store graph uid)))))
    (let [result (change-name!)]
      (doseq [graph graphs]
        (directory/show! graph (graph-access/people store graph uid)))
      result)))
