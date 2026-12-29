(ns athens.features.queries.core
  "Queries. A query is a block that lists the blocks of one type that meet its
  conditions. It can be pinned in the left sidebar.

  Load this library to get queries drawn and their \"/\" command."
  (:require
    ["/components/Icons/Icons"             :refer [BookmarkFillIcon BookmarkIcon FilterIcon TrashIcon]]
    ["@chakra-ui/react"                    :refer [MenuItem]]
    [athens.common-db                      :as common-db]
    [athens.common-events                  :as common-events]
    [athens.common-events.graph.composite  :as composite-ops]
    [athens.db                             :as db]
    [athens.features.block-types.core      :as block-types]
    [athens.features.editor.core           :as editor]
    [athens.features.graph.core            :as graph]
    [athens.features.outline.core          :as outline]
    [athens.features.properties.core       :as properties]
    [athens.features.queries.impl.handlers :as handlers]
    [athens.features.queries.impl.run      :as run]
    [athens.features.queries.impl.view     :as view]
    [athens.lib.embeds.core                :as embeds]
    [athens.subs                           :as subs]
    [re-frame.core                         :as rf]))


;; What a new query has. Nothing shows a value that nobody picked, so these are written.
(def ^:private first-settings
  {(str handlers/prefix "layout")         "table"
   (str handlers/prefix "sort/by")        ":create/time"
   (str handlers/prefix "sort/direction") "desc"})


(defn make!
  "Turns the block `uid` into a query: a table, newest first. Does nothing when it is
  one. The block is one before this returns, so the next key goes to the query. It is
  one step to undo. `uid` can be the one that the block goes by inside an embed. Call
  this from a DOM event handler only."
  [uid]
  (let [uid      (embeds/own-uid uid)
        snapshot @db/dsdb]
    (when-not (= handlers/entity-type (common-db/get-entity-type snapshot [:block/uid uid]))
      (let [ops (into (properties/put snapshot uid ":entity/type" handlers/entity-type)
                      (mapcat (fn [[prop-name value]]
                                (properties/put snapshot uid prop-name value)))
                      first-settings)]
        (rf/dispatch-sync [:resolve-transact-forward
                           (->> ops
                                (composite-ops/make-consequence-op {:op/type :query/convert})
                                common-events/build-atomic-event)])))))


(defn query?
  "Checks whether the block `uid` is a query."
  [uid]
  (= handlers/entity-type (graph/block-type uid)))


(defn results
  "Returns what the query `uid` finds now, as a map:

  - `:rows`: a vector of the blocks in the order of the query. Each is a map as
    `athens.features.types.core/values` returns it. It is empty when nothing matches,
    and when the query cannot tell yet.
  - `:on-its-way`: nil when all is here. Otherwise the arguments of
    `athens.features.graph.core/loading?`.

  A view follows the answer."
  [uid]
  (let [query (graph/block uid)]
    (if (graph/loading? :block uid)
      {:rows [] :on-its-way [:block uid]}
      (run/evaluate query))))


(defn pinned
  "Returns the `uid` of each query that is pinned in the left sidebar, or an empty
  vector. A block that is pinned and is no query does not count. A view follows the
  answer."
  []
  (into []
        (comp (filter #(= handlers/entity-type
                          (-> % :block/properties (get ":entity/type") :block/string)))
              (map :block/uid))
        (graph/blocks-with handlers/pinned-key "true")))


(block-types/register! handlers/entity-type
                       {:switch   :queries
                        :slots    (constantly handlers/settings-keys)
                        :renderer (fn [_] (view/->QueryView))})


(def ^:private command
  "What the \"/\" menu offers: a new query."
  {:id      ::query
   :after   "Todo"
   :entries (fn [db]
              (when (:queries (subs/feature-flags-value db))
                [{:caption "Query" :icon FilterIcon}]))
   :run!    (fn [{:keys [uid]} _caption]
              (make! uid))})


(editor/add-command! command)


;; The menu of a block

(defn- menu-items
  "Returns what a query adds to the menu of its block `uid`, or nil when the block is
  not a query. That is the entry that pins or unpins it. A query with nothing but
  properties under it also gets the entry that deletes it."
  [uid]
  (when (query? uid)
    (let [pinned? (= "true" (-> (graph/block uid) :block/properties (get handlers/pinned-key) :block/string))]
      [:<>
       [:> MenuItem {:value   (if pinned? "unpin-query" "pin-query")
                     :onClick #(handlers/set-pinned! uid (not pinned?))}
        [:> (if pinned? BookmarkFillIcon BookmarkIcon)]
        (if pinned? "Unpin from sidebar" "Pin to sidebar")]
       ;; A query block has no text to empty with Backspace on a touch screen,
       ;; so the menu is its way out while nothing is under it.
       (when (editor/can-delete? uid)
         [:> MenuItem {:value   "delete-query"
                       :onClick #(editor/delete-block! :query/menu-delete uid)}
          [:> TrashIcon]
          "Delete query"])])))


(outline/add-menu-items!
  {:id    ::query
   :place :open
   :items (fn [{:keys [uid]}] (menu-items uid))})
