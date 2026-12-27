(ns athens.self-hosted.web.api-v1.ops
  "The operations that change the graph, as the API has them: flat, with a `type`.
  Inside, an operation has the form of `athens.common-events.graph.schema`."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events.graph.atomic    :as atomic]
    [athens.common-events.graph.composite :as composite]
    [athens.self-hosted.web.api-v1.schema :as schema]
    [malli.util                           :as malli.util]))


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
  [:uid {:description "The block. For a new one, choose a uid that no other block has: `block/new` with the uid of one that is there moves it."}
   [:string {:min 1}]])


(def ^:private title
  [:title {:description "The page."} [:string {:min 1}]])


(def ^:private fields
  "What each type of operation has, besides its `type`."
  {"block/new"       [uid [:position place]]
   "block/save"      [uid [:string {:description "The whole new text. A page that it links to is made when it is not there."} :string]
                      [:was {:optional    true
                             :description "The text that you read. When the block had another text just before this request, nothing is changed and the answer is 409, so you never write over what someone else wrote."} :string]]
   "block/open"      [uid [:open :boolean]]
   "block/move"      [uid [:position place]]
   "block/remove"    [uid]
   "page/new"        [title]
   "page/rename"     [title [:to {:description "The new title. Links to the page follow."} [:string {:min 1}]]]
   "page/merge"      [title [:to {:description "The page that gets the blocks and the links."} :string]]
   "page/remove"     [title]
   "shortcut/new"    [title]
   "shortcut/remove" [title]
   "shortcut/move"   [title [:position [:map
                                        [:title {:description "Another shortcut."} :string]
                                        [:relation [:enum "before" "after"]]]]]})


(def ^:private op
  (schema/named "Operation"
                ;; Closed here: `edge/coercion` does not see into a schema with a name.
                (malli.util/closed-schema
                  (into [:multi {:dispatch :type}]
                        (for [[type fields] (sort-by key fields)]
                          [type (into [:map [:type [:= type]]] fields)])))))


(def ^:private most-ops
  "Nobody else can write while a request is made. 500 new blocks can take 4 seconds."
  500)


(def request
  [:map
   [:id {:optional    true
         :description "A UUID that you choose for this change. When it is sent again with the same id, for example because the answer got lost, it is made only once. Never use an id for another change: that one would not be made."}
    :uuid]
   [:ops {:description "Made in this order, all or none."}
    [:vector {:min 1 :max most-ops} op]]])


(def saved
  [:map
   [:id {:description "The id of the change, chosen by the server when the request had none."} :uuid]
   [:seq {:description "Its place in the history of the graph."} pos-int?]])


(defn- internal-place
  [{:keys [uid title relation property]}]
  (assoc (if uid {:block/uid uid} {:page/title title})
         :relation (if property {:page/title property} (keyword relation))))


(defn- save
  "A link is one only when its page is there. Making a page that is there does nothing."
  [uid string]
  (conj (mapv atomic/make-page-new-op (sort (common-db/find-page-links string)))
        (atomic/make-block-save-op uid string)))


(defn- internal
  "The operations, inside, for one of the API."
  [{:keys [type uid title to position] :as op}]
  (case type
    "block/save"      (save uid (:string op))
    "block/new"       [(atomic/make-block-new-op uid (internal-place position))]
    "block/open"      [(atomic/make-block-open-op uid (:open op))]
    "block/move"      [(atomic/make-block-move-op uid (internal-place position))]
    "block/remove"    [(atomic/make-block-remove-op uid)]
    "page/new"        [(atomic/make-page-new-op title)]
    "page/rename"     [(atomic/make-page-rename-op title to)]
    "page/merge"      [(atomic/make-page-merge-op title to)]
    "page/remove"     [(atomic/make-page-remove-op title)]
    "shortcut/new"    [(atomic/make-shortcut-new-op title)]
    "shortcut/remove" [(atomic/make-shortcut-remove-op title)]
    "shortcut/move"   [(atomic/make-shortcut-move-op title (internal-place position))]))


(defn texts-read
  "Pairs of a block's uid and the text that the sender of a request read there."
  [{:keys [ops]}]
  (for [{:keys [uid was]} ops :when was] [uid was]))


(defn as-one
  "The one operation, for the graph, that does what a request asks for. Nil when that
  is too much: a text makes a page for each link in it."
  [{:keys [ops]}]
  (let [ops (into [] (comp (mapcat internal) (take (inc (* 2 most-ops)))) ops)]
    (cond
      (< (* 2 most-ops) (count ops)) nil
      (= 1 (count ops))              (first ops)
      :else                          (composite/make-consequence-op {:op/type :api/ops} ops))))
