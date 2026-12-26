(ns athens.self-hosted.web.api-v1.ops
  "The operations that change the graph, as the API has them: flat, with a `type`.
  Inside, an operation has the form of `athens.common-events.graph.schema`."
  (:require
    [athens.common-events.graph.atomic    :as atomic]
    [athens.common-events.graph.composite :as composite]
    [athens.self-hosted.web.api-v1.schema :as schema]))


(def ^:private place
  "Where a block goes."
  [:or
   [:map
    [:uid {:description "A block."} :string]
    [:relation {:description "`first` and `last` put it under that block, the others beside it."}
     [:enum "first" "last" "before" "after"]]]
   [:map
    [:title {:description "A page."} :string]
    [:relation [:enum "first" "last"]]]
   [:map
    [:uid :string]
    [:property {:description "Makes it the value of this property of the block. A property is named after a page, which has to exist."} :string]]
   [:map
    [:title :string]
    [:property {:description "Makes it the value of this property of the page. A property is named after a page, which has to exist."} :string]]])


(def ^:private uid
  [:uid {:description "The block. For a new one, choose a uid that no other block has."} :string])


(def ^:private title
  [:title {:description "The page."} :string])


(def ^:private fields
  "What each type of operation has, besides its `type`."
  {"block/new"       [uid [:position place]]
   "block/save"      [uid [:string {:description "The whole new text."} :string]]
   "block/open"      [uid [:open :boolean]]
   "block/move"      [uid [:position place]]
   "block/remove"    [uid]
   "page/new"        [title]
   "page/rename"     [title [:to {:description "The new title. Links to the page follow."} :string]]
   "page/merge"      [title [:to {:description "The page that gets the blocks and the links."} :string]]
   "page/remove"     [title]
   "shortcut/new"    [title]
   "shortcut/remove" [title]
   "shortcut/move"   [title [:position [:map
                                        [:title {:description "Another shortcut."} :string]
                                        [:relation [:enum "before" "after"]]]]]})


(def ^:private op
  (schema/named "Operation"
                (into [:multi {:dispatch :type}]
                      (for [[type fields] (sort-by key fields)]
                        [type (into [:map [:type [:= type]]] fields)]))))


(def request
  [:map
   [:id {:optional    true
         :description "A UUID that you choose for this change. When it is sent again with the same id, for example because the answer got lost, it is made only once."}
    :uuid]
   [:ops {:description "Made in this order, all or none."}
    [:vector {:min 1 :max 10000} op]]])


(def saved
  [:map
   [:id {:description "The id of the change, chosen by the server when the request had none."} :uuid]
   [:seq {:description "Its place in the history of the graph."} pos-int?]])


(defn- internal-place
  [{:keys [uid title relation property]}]
  (assoc (if uid {:block/uid uid} {:page/title title})
         :relation (if property {:page/title property} (keyword relation))))


(defn- internal
  [{:keys [type uid title to position] :as op}]
  (case type
    "block/new"       (atomic/make-block-new-op uid (internal-place position))
    "block/save"      (atomic/make-block-save-op uid (:string op))
    "block/open"      (atomic/make-block-open-op uid (:open op))
    "block/move"      (atomic/make-block-move-op uid (internal-place position))
    "block/remove"    (atomic/make-block-remove-op uid)
    "page/new"        (atomic/make-page-new-op title)
    "page/rename"     (atomic/make-page-rename-op title to)
    "page/merge"      (atomic/make-page-merge-op title to)
    "page/remove"     (atomic/make-page-remove-op title)
    "shortcut/new"    (atomic/make-shortcut-new-op title)
    "shortcut/remove" (atomic/make-shortcut-remove-op title)
    "shortcut/move"   (atomic/make-shortcut-move-op title (internal-place position))))


(defn as-one
  "The one operation, for the graph, that does what a request asks for."
  [{:keys [ops]}]
  (let [ops (mapv internal ops)]
    (if (= 1 (count ops))
      (first ops)
      (composite/make-consequence-op {:op/type :api/ops} ops))))
