(ns athens.features.types.core-test
  "What the types of people promise. Uses only its public functions."
  (:require
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    ["react-dom" :refer [flushSync]]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as resolver]
    [athens.db                            :as db]
    [athens.features.block-types.core     :as block-types]
    [athens.features.graph.core           :as graph]
    [athens.features.people.core          :as people]
    [athens.features.records.core         :as records]
    [athens.features.types.core           :as types]
    [athens.lib.embeds.core               :as embeds]
    [cljs.test                            :refer-macros [deftest is testing use-fixtures]]
    [clojure.string                       :as str]
    [datascript.core                      :as d]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]
    [reagent.dom.client                   :as rdom]))


(def ^:private saved (atom nil))


;; The operations that the library asked the app to apply, by their type.
(def ^:private sent (atom []))


(defn- edit!
  [op]
  (resolver/resolve-transact! db/dsdb (-> (common-events/build-atomic-event op)
                                          (common-events/add-presence "Ada")
                                          (assoc :event/create-time 4000))))


(defn- page!
  [title uid]
  (edit! (atomic-ops/make-page-new-op title uid)))


(defn- block!
  [uid position text]
  (edit! (atomic-ops/make-block-new-op uid position))
  (edit! (graph-ops/build-block-save-op @db/dsdb uid text)))


(defn- property!
  "Gives the block `uid` the property `k` with `value`. Returns the uid of the property."
  [uid k value]
  (let [[property ops] (graph-ops/build-path @db/dsdb [:block/uid uid] [k])]
    (run! edit! ops)
    (edit! (graph-ops/build-block-save-op @db/dsdb property value))
    property))


(defn- under
  [uid]
  {:block/uid uid :relation :last})


(defn- on
  [title]
  {:page/title title :relation :last})


;; Zine is a type with Rating, a choice, then Author. Atlas is a type with no property.
;; Status is a choice property whose value Done means complete.
(defn- fill!
  []
  (page! "Zine" "zine00001")
  (page! "Atlas" "atlas0001")
  (page! "Status" "stat00001")
  (page! "Rating" "rate00001")
  (page! "Home" "home00001")
  (let [props (property! "zine00001" ":type/properties" "")]
    (block! "p1status1" (under props) "[[Status]]")
    (block! "p2rating2" (under props) "[[Rating]]")
    (block! "p3author3" (under props) "[[Author]]"))
  (property! "atlas0001" ":type/properties" "")
  (property! "stat00001" ":property/kind" "choice")
  (let [choices (property! "stat00001" ":property/enum" "")]
    (block! "choiceto1" (under choices) "To do")
    (block! "choicedn2" (under choices) "Done")
    (property! "choicedn2" ":property/complete" "true"))
  (property! "rate00001" ":property/kind" "number")
  (block! "book00001" (on "Home") "a zine about maps")
  (property! "book00001" ":entity/type" "[[Zine]]")
  (property! "book00001" "Status" "((choiceto1))")
  (block! "plain0001" (on "Home") "just text")
  (block! "keyed0001" (on "Home") "has a property")
  (property! "keyed0001" "Colour" "red")
  (block! "inner0001" (on "Home") "has only internal ones")
  (property! "inner0001" "athens/comment/threads" "x"))


(defn- comes!
  "Puts these records in the graph, as the server sends them."
  [records]
  (let [change {:put records}]
    (d/transact! db/dsdb (records/tx @db/dsdb change))
    (graph/told! @db/dsdb change change)))


(defn- part!
  "Leaves the browser with a part of the graph: what counts the types, and the page of
  the property Rating without what is on it. `ask` gets more. Returns the whole graph."
  [ask]
  (let [server @db/dsdb]
    (d/reset-conn! db/dsdb common-db/empty-db)
    (graph/forget!)
    (graph/on-missing! ask)
    (comes! (map #(records/of server %) [(common-db/get-page-uid server ":type/properties") "rate00001"]))
    (r/flush)
    server))


(use-fixtures :each
  (let [restore (atom nil)]
    {:before (fn []
               (reset! saved [@db/dsdb @rf-db/app-db])
               (d/reset-conn! db/dsdb @(common-db/create-conn))
               (reset! rf-db/app-db {})
               (graph/follow!)
               (fill!)
               (reset! sent [])
               (reset! restore (rf/make-restore-fn))
               (rf/reg-event-fx :resolve-transact-forward
                                (fn [_ [_ {:event/keys [op]}]]
                                  (swap! sent conj (:op/type (:op/trigger op)))
                                  (resolver/resolve-transact! db/dsdb {:event/id (random-uuid) :event/type :op/atomic :event/op op})
                                  nil)))
     :after  (fn []
               (@restore)
               (graph/pause!)
               (graph/forget!)
               (graph/on-missing! (constantly false))
               (d/reset-conn! db/dsdb (first @saved))
               (reset! rf-db/app-db (second @saved)))}))


(defn- with-drawn
  "Draws `hiccup` and gives the element it is in to `f`."
  [hiccup f]
  (let [el   (js/document.createElement "div")
        _    (js/document.body.appendChild el)
        root (rdom/create-root el)]
    (try
      (flushSync #(rdom/render root [:> ChakraProvider {:value theme}
                                     [:> ContextMenuProvider hiccup]]))
      (f el)
      (finally
        (rdom/unmount root)
        (.remove el)))))


(defn- drawn-text
  [hiccup]
  (with-drawn hiccup #(.-textContent %)))


(defn- block
  [uid]
  (common-db/get-block-document @db/dsdb [:block/uid uid]))


(defn- property-text
  [uid k]
  (-> (block uid) :block/properties (get k) :block/string))


(deftest the-names-of-your-types
  (testing "are the titles of the type pages, sorted"
    (is (= ["Atlas" "Zine"] (:names (types/all))))
    (is (false? (:loading? (types/all)))))
  (testing "are followed by a view"
    (let [seen (atom [])
          view (r/track! #(swap! seen conj (:names (types/all))))]
      (page! "Comic" "comic0001")
      (property! "comic0001" ":type/properties" "")
      (r/flush)
      (is (= ["Atlas" "Comic" "Zine"] (last @seen)))
      (r/dispose! view)))
  (testing "calls at once when they are here"
    (let [called (atom 0)]
      (is (nil? (types/all #(swap! called inc))))
      (is (= 1 @called))))
  (testing "calls when those on their way are here, and says so until then"
    (let [called (atom 0)
          asked  (atom [])
          server (part! #(do (swap! asked conj %) true))]
      (types/all #(swap! called inc))
      (is (true? (:loading? (types/all))))
      (is (zero? @called))
      (comes! (records/pages server))
      (run! graph/answered! @asked)
      (is (= 1 @called)))))


(deftest the-types-without-a-connection
  (testing "are never called for"
    (let [called (atom 0)]
      (part! (constantly false))
      (types/all #(swap! called inc))
      (is (zero? @called)))))


(deftest making-a-block-one-of-a-type
  (testing "gives it the type and the text"
    (types/make! "plain0001" "Zine" "just text, typed")
    (is (= "[[Zine]]" (property-text "plain0001" ":entity/type")))
    (is (= "just text, typed" (:block/string (block "plain0001"))))
    (is (= [:type/convert-block] @sent)))
  (testing "leaves a block with one type"
    (types/make! "plain0001" "Atlas" nil)
    (is (= "[[Atlas]]" (property-text "plain0001" ":entity/type"))))
  (testing "keeps the saved text for a nil text"
    (types/make! "keyed0001" "Zine" nil)
    (is (= "has a property" (:block/string (block "keyed0001"))))
    (is (= "red" (property-text "keyed0001" "Colour"))))
  (testing "opens its fields"
    (is (contains? (:typed.creation/creating @rf-db/app-db) "plain0001"))))


(defn- type-of-plain
  []
  [:span.drawn (str (graph/block-type "plain0001"))])


(deftest the-fields-are-drawn-when-make-returns
  (with-drawn [type-of-plain]
    (fn [el]
      (types/make! "plain0001" "Zine" nil)
      (is (= "[[Zine]]" (.-textContent (.querySelector el ".drawn")))))))


(deftest what-a-typed-block-shows-itself
  (testing "is its type and the properties of that type, in their order"
    (is (= [":entity/type" "Status" "Rating" "Author"] (types/slots "[[Zine]]")))
    (is (= [":entity/type"] (types/slots "[[Atlas]]"))))
  (testing "is nothing for what is not one of your types"
    (is (= [] (types/slots "[[Home]]")))
    (is (= [] (types/slots "[[Nowhere]]")))
    (is (= [] (types/slots "[[athens/query]]")))
    (is (= [] (types/slots "Zine")))
    (is (= [] (types/slots "[[Zine]] and more")))
    (is (= [] (types/slots nil))))
  (testing "is followed by a view"
    (let [seen (atom [])
          view (r/track! #(swap! seen conj (types/slots "[[Zine]]")))]
      (edit! (atomic-ops/make-block-remove-op "p3author3"))
      (r/flush)
      (is (= [":entity/type" "Status" "Rating"] (last @seen)))
      (r/dispose! view))))


(deftest a-block-as-values
  (testing "has each property by name, with its text"
    (is (= {":block/uid"      "u1"
            ":block/string"   "title"
            "Status"          "((x1))"
            "Note"            ""
            ":create/auth"    "Ada"
            ":create/time"    11
            ":last-edit/auth" "Bob"
            ":last-edit/time" 33}
           (types/values {:block/uid        "u1"
                          :block/string     "title"
                          :block/properties {"Status" {:block/string "((x1))"}
                                             "Note"   {:block/string ""}}
                          :block/create     {:event/auth {:presence/id "Ada"} :event/time {:time/ts 11}}
                          :block/edits      [{:event/auth {:presence/id "Cy"} :event/time {:time/ts 22}}
                                             {:event/auth {:presence/id "Bob"} :event/time {:time/ts 33}}]}))))
  (testing "has nil for what the block does not say"
    (is (= {":block/uid" "u2" ":block/string" nil ":create/auth" nil ":create/time" nil
            ":last-edit/auth" nil ":last-edit/time" nil}
           (types/values {:block/uid "u2"})))))


(deftest the-plain-text-of-a-value
  (testing "is the text of the block that a link to a block names"
    (is (= "just text" (types/label "((plain0001))")))
    (is (= "((nowhere01))" (types/label "((nowhere01))"))))
  (testing "is the title of the page that a link to a page names"
    (is (= "Roadmap" (types/label "[[Roadmap]]"))))
  (testing "is the text as it is otherwise, also around a link"
    (is (= "plain" (types/label "plain")))
    (is (= "[[Roadmap]] and [[Budget]]" (types/label "[[Roadmap]] and [[Budget]]")))
    (is (= " [[Roadmap]] " (types/label " [[Roadmap]] ")))
    (is (= "see ((plain0001))" (types/label "see ((plain0001))")))
    (is (= "[[a\nb]]" (types/label "[[a\nb]]")) "a link is on one line")
    (is (= "[[]]" (types/label "[[]]"))))
  (testing "is nil for blank text"
    (is (nil? (types/label "")))
    (is (nil? (types/label "  ")))
    (is (nil? (types/label nil)))))


(deftest what-a-condition-on-a-property-can-ask
  (testing "is the tests for its sort of property, in order"
    (let [{:keys [tests]} (types/property "Status")]
      (is (= [["is" :choice] ["is not" :choice] ["is complete" nil] ["is not complete" nil] ["is empty" nil]]
             (map (juxt :op :operand) tests))))
    (is (= ["=" "<" ">" "is empty"] (map :op (:tests (types/property "Rating")))))
    (is (= ["contains" "is empty" "is not empty"] (map :op (:tests (types/property "Nowhere"))))))
  (testing "offers the choices of a choice property, in order"
    (is (= ["To do" "Done"] ((:choices (types/property "Status"))))))
  (testing "offers you and everyone for a person"
    (page! "Owner" "owner0001")
    (property! "owner0001" ":property/kind" "person")
    (reset! rf-db/app-db {:users/directory ["Cleo" "Bob"]})
    (rf/clear-subscription-cache!)
    (is (= (into ["me"] (people/everyone))
           ((:choices (types/property "Owner")))))
    (is (< 1 (count ((:choices (types/property "Owner")))))))
  (testing "offers nothing for another"
    (is (= [] ((:choices (types/property "Rating"))))))
  (testing "checks whether a text passes a test"
    (let [passes? (:passes? (types/property "Status"))]
      (is (true? (passes? "is" "Done" "((choicedn2))" "Ada")))
      (is (false? (passes? "is" "Done" "((choiceto1))" "Ada")))
      (is (true? (passes? "is complete" nil "((choicedn2))" "Ada"))))
    (is (true? ((:passes? (types/property "Rating")) ">" "9" "10" "Ada")))
    (page! "Helper" "help00001")
    (property! "help00001" ":property/kind" "person")
    (let [passes? (:passes? (types/property "Helper"))]
      (is (true? (passes? "is" "me" "[[@Ada]]" "Ada")))
      (is (false? (passes? "is" "me" "[[@Bob]]" "Ada")))))
  (testing "says when the sort is on its way"
    (is (false? ((:loading? (types/property "Rating")))))
    (part! (constantly true))
    (is (true? ((:loading? (types/property "Rating")))))))


(deftest the-checkbox-of-a-block
  (testing "is drawn when its type has a choice with a value that means complete"
    (is (str/includes? (with-drawn [types/checkbox "book00001"] #(.-innerHTML %)) "To do")))
  (testing "is nothing otherwise"
    (is (nil? (types/checkbox "plain0001")))
    (is (nil? (types/checkbox "nowhere01")))
    (types/make! "plain0001" "Atlas" nil)
    (is (nil? (types/checkbox "plain0001")))))


(deftest what-the-page-of-a-type-or-property-defines
  (testing "has the properties of a type"
    (let [text (drawn-text (types/page-section :type "Zine"))]
      (is (str/includes? text "Type /Zine in any block to make one."))
      (is (str/includes? text "Author"))))
  (testing "is nothing for a page that is not a type"
    (is (nil? (types/page-section :type "Home"))))
  (testing "has the sort of a property and its values"
    (let [text (drawn-text (types/page-section :property "Status"))]
      (is (str/includes? text "Property kind"))
      (is (str/includes? text "Complete value"))))
  (testing "is nil for another kind"
    (is (nil? (types/page-section :block "Zine"))))
  (testing "names the properties that it draws"
    (is (= [":type/properties"] (types/page-slots "Zine"))))
  (testing "names none for a page that is not a type"
    (is (nil? (types/page-slots "Home")))))


(defn- entry
  "The text of a menu entry and a function that picks it."
  [item]
  (when item
    [(last item) (:onClick (nth item 2))]))


(def block-menu-items
  "What the entry that the library adds to the menu of a block draws."
  @#'types/block-menu-items)


(deftest the-entries-of-the-menu-of-a-page
  (testing "make a page a type"
    (let [[text pick!] (entry (types/page-menu-items "Home"))]
      (is (= "Make this page a type" text))
      (pick!)
      (is (= ["Atlas" "Home" "Zine"] (:names (types/all))))))
  (testing "stop it from being one"
    (let [[text pick!] (entry (types/page-menu-items "Home"))]
      (is (= "Stop being a type" text))
      (pick!)
      (is (= ["Atlas" "Zine"] (:names (types/all)))))))


(deftest the-entry-of-the-menu-of-a-block
  (testing "makes a type from the properties of the block"
    (let [[text pick!] (entry (block-menu-items "keyed0001"))]
      (is (= "Make a type from these properties" text))
      (let [dispatched (atom [])]
        (with-redefs [rf/dispatch #(swap! dispatched conj %)]
          (pick!))
        (is (= ["keyed0001"] (map second @dispatched))))))
  (testing "takes the uid of a block inside an embed inside an embed"
    (let [dispatched (atom [])]
      (with-redefs [rf/dispatch #(swap! dispatched conj %)]
        ((second (entry (block-menu-items (embeds/inside (embeds/inside "keyed0001" "outer1") "inner2"))))))
      (is (= ["keyed0001"] (map second @dispatched)))))
  (testing "is not there for a block that has a type, or no property for one"
    (is (nil? (block-menu-items "book00001")))
    (is (nil? (block-menu-items "plain0001")))
    (is (nil? (block-menu-items "inner0001")))
    (is (nil? (block-menu-items "nowhere01")))))


(deftest loading-the-library
  (testing "draws the blocks of a type"
    (is (= :athens/typed (:key (block-types/renderer-for "[[Zine]]"))))
    (is (= "[[Home]]" (:key (block-types/renderer-for "[[Home]]")))))
  (testing "offers each type in the menu, under its own label, with no built-in entry to follow"
    (let [entries ((:entries @#'types/command) {})]
      (is (= ["Atlas" "Zine"] (map :caption entries)))
      (is (= ["Your types" "Your types"] (map :section entries)))
      (is (nil? (:after @#'types/command)))))
  (testing "makes the block one of the type that is picked"
    ((:run! @#'types/command) {:uid "plain0001" :text "picked"} "Atlas")
    (is (= "[[Atlas]]" (property-text "plain0001" ":entity/type")))
    (is (= "picked" (:block/string (block "plain0001"))))))
