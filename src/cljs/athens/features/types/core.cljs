(ns athens.features.types.core
  "The types that people make (ADR-0008). A type is a page that is marked as one,
  and it lists properties. A block is one of a type when its `:entity/type` is a
  link to that page. The block then shows one field for each property.

  Load this library to get its blocks drawn and its entries in the \"/\" menu."
  (:require
    ["/components/Icons/Icons"                  :refer [TemplateIcon]]
    ["@chakra-ui/react"                         :refer [MenuItem]]
    [athens.features.editor.core                :as editor]
    [athens.features.graph.core                 :as graph]
    [athens.features.outline.core               :as outline]
    [athens.features.people.core                :as people]
    [athens.features.types.impl.creation        :as creation]
    [athens.features.types.impl.db              :as types-db]
    [athens.features.types.impl.handlers        :as handlers]
    [athens.features.types.impl.kinds           :as kinds]
    [athens.features.types.impl.naming          :as naming]
    [athens.features.types.impl.property-schema :as property-schema]
    [athens.features.types.impl.type-schema     :as type-schema]
    [athens.features.types.impl.typed-block     :as typed-block]
    [athens.lib.embeds.core                     :as embeds]
    [athens.lib.links.core                      :as links]
    [clojure.string                             :as str]
    [re-frame.core                              :as rf]
    [reagent.core                               :as r]))


;; The types

(defn all
  "Without `f`, returns a map with `:names`, the sorted titles of every type of the graph, and
  `:loading?`, true while some are on their way. A view follows the answer.

  With `f`, asks for the types and calls `f` when all of them are here. That can be
  before this returns. Without a connection to get them, `f` is not called."
  ([]
   {:names    (types-db/all-types)
    :loading? (types-db/types-loading?)})
  ([f]
   (types-db/when-types-here! f)
   nil))


(defn make!
  "Makes the block `block-uid` one of the type `title`, in place of a type that it
  had, and opens its fields. Saves `text` as the text of the block. A nil `text` keeps
  the saved text. The block and the type must be here.

  The block is drawn anew before this returns, so the next key goes to it. Call this
  from a DOM event handler only."
  [block-uid title text]
  (rf/dispatch-sync [::creation/start! block-uid])
  (handlers/convert-block-to-type! block-uid title text)
  (r/flush))


(def slots
  "Returns the names of the properties that a block shows itself when its
  `:entity/type` is `entity-type`, so that nobody shows them twice. They are
  `\":entity/type\"` and then the properties of the type in their order. Returns an
  empty vector when `entity-type` is not one of your types."
  types-db/slots)


;; Values and properties

(defn values
  "Returns the block as a map from name to text. It has each property of the block by
  its name, with the text of that property. It also has `\":block/uid\"`,
  `\":block/string\"`, and who wrote and last edited it and when: `\":create/auth\"`,
  `\":create/time\"`, `\":last-edit/auth\"` and `\":last-edit/time\"`. Each of these
  is nil when the block does not say. The two times are numbers, in milliseconds since
  1970. All values are as stored, with links not resolved."
  [{:block/keys [uid string properties create edits]}]
  (let [edit (last edits)]
    (merge {":block/uid"    uid
            ":block/string" string}
           (update-vals (or properties {}) :block/string)
           {":create/auth"    (get-in create [:event/auth :presence/id])
            ":create/time"    (get-in create [:event/time :time/ts])
            ":last-edit/auth" (get-in edit [:event/auth :presence/id])
            ":last-edit/time" (get-in edit [:event/time :time/ts])})))


(defn label
  "Returns the plain text to show for the text of a property. A link to a block is
  the text of that block, and a link to a page is its title. Other text stays as it
  is, also text around a link. Returns nil for blank text."
  [value]
  (when-not (str/blank? value)
    (let [uid (links/linked-uid value)]
      (cond
        ;; Only a link with nothing around it, on one line.
        (re-find #"[\r\n]" value) value

        (and (seq uid) (= value (links/block-ref uid)))
        (or (:block/string (graph/heading uid)) value)

        ;; An empty link stays as it is.
        :else (or (not-empty (links/title-or-text value)) value)))))


(defn property
  "Returns what a condition on the property `property-name` can ask, as a map:

  - `:tests`: the tests in the order to offer them. Each is a map with `:op`, such as
    `\"is\"`, and `:operand`, the sort of value that it takes: nil, `:text`,
    `:choice`, `:person`, `:page`, `:date`, `:days` or `:number`.
  - `:choices`: a function that returns what to pick from for `:choice` and
    `:person`. For a person, `\"me\"` comes first. It is empty for other properties.
  - `:passes?`: a function of an op, the value to compare with, the text of the
    property and the name of the person who looks. Checks whether the text passes.
  - `:loading?`: a function that checks whether the sort of the property is still on
    its way. It reads as text until then.

  A view follows what the functions read."
  [property-name]
  (let [kind    (kinds/property-kind-reactive property-name)
        choices (delay (when (= kind "choice") (kinds/choice-values-reactive property-name)))]
    {:tests    (kinds/conditions kind)
     :choices  (fn []
                 (case kind
                   "choice" (mapv :label @choices)
                   "person" (into [kinds/me-operand] (people/everyone))
                   []))
     :passes?  (fn [op operand value me]
                 (kinds/matches? kind op operand value {:choices @choices :me me}))
     :loading? (fn [] (kinds/loading? property-name))}))


;; Drawing

(defn checkbox
  "Draws the checkbox of the block `block-uid`, or nothing when its type has none. A
  type has one when it has a choice property with a value that means complete."
  [block-uid]
  (let [title (types-db/type-title (graph/block-type block-uid))]
    (when-let [property (and title (typed-block/checkbox-property
                                     (types-db/type-properties-reactive title)))]
      [typed-block/checkbox-el block-uid property])))


(defn page-section
  "Draws what the page `title` defines. With `:type`, the properties of the type, or
  nothing when the page is not a type. With `:property`, the sort of the property and
  its values. Returns nil for another `kind`."
  [kind title]
  (case kind
    :type     (when (types-db/type-page-reactive? title)
                [type-schema/type-schema-el title])
    :property [property-schema/property-schema-el title]
    nil))


(defn page-slots
  "Returns the names of the properties of the page `title` that `page-section` with
  `:type` draws, so that nobody shows them twice. Returns nil when the page is not a
  type. A view follows the answer."
  [title]
  (when (types-db/type-page-reactive? title)
    [types-db/properties-key]))


(defn- menu-item
  [value on-click text]
  [:> MenuItem {:value value :onClick on-click}
   [:> TemplateIcon]
   text])


(defn- block-menu-items
  "The entry that makes a type from the properties of the block `id`, or nil when it
  has a type or no property for one."
  [id]
  (let [uid (embeds/own-uid id)]
    (when (and (nil? (graph/block-type uid))
               (seq (handlers/type-candidate-keys (:block/properties (graph/block uid)))))
      (menu-item "make-type"
                 #(rf/dispatch [::naming/prompt uid])
                 "Make a type from these properties"))))


(defn page-menu-items
  "Returns the entry of the menu of the page `title` that makes it a type, or the one
  that stops it being one."
  [title]
  (if (types-db/type-page-reactive? title)
    (menu-item "unmake-type" #(handlers/unmake-type! title) "Stop being a type")
    (menu-item "make-type" #(handlers/make-page-a-type! title) "Make this page a type")))


;; The menu of a block
(outline/add-menu-items!
  {:id    ::types
   :place :open
   :rank  1
   :items (fn [{:keys [uid]}] (block-menu-items uid))})


(def ^:private command
  "What the \"/\" menu offers: each type, under its own label."
  {:id         ::types
   :entries    (fn [_db]
                 (for [title (:names (all))]
                   {:caption title :icon TemplateIcon :section "Your types"}))
   :run!       (fn [{:keys [uid text]} title]
                 (make! uid title text))
   :waiting?   (fn [] (:loading? (all)))
   :when-here! all})


(editor/add-command! command)
