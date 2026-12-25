(ns athens.types.properties.kinds
  "Property kinds (ADR-0008). A property's kind lives on its property page
  (the page whose title is the property key) as a :property/kind
  property, next to :property/enum for choice values - so it applies to
  every block and every type that uses the property.

  Stored value shapes, one per kind:
  - text   - the property block's own text, as-is
  - choice - a ((uid)) ref to one of the property page's :property/enum
             children; one child may carry :property/complete \"true\"
  - date   - a plain ISO date string (\"2026-11-22\")
  - person - a [[@Display Name]] page ref (the @mention convention)
  - page   - a [[Page Title]] ref
  - number - plain text that parses as a number

  The value helpers and condition matching below are pure; only the
  *-reactive readers subscribe."
  (:require
    [athens.common-db :as common-db]
    [athens.dates     :as dates]
    [athens.reactive  :as reactive]
    [clojure.string   :as str]
    [tick.core        :as t]))


(def kind-key ":property/kind")
(def enum-key ":property/enum")
(def complete-key ":property/complete")


(def KINDS ["text" "choice" "date" "person" "page" "number"])


(def kind-labels
  {"text"   "Text"
   "choice" "Choice"
   "date"   "Date"
   "person" "Person"
   "page"   "Page"
   "number" "Number"})


(defn normalize-kind
  [raw]
  (let [k (some-> raw str/trim str/lower-case)]
    (if (some #{k} KINDS) k "text")))


;; Reading kinds and choice values


(defn property-kind
  "Kind of property `key` in `db` (non-reactive)."
  [db key]
  (-> (common-db/get-block-property-document db [:node/title key])
      (get kind-key)
      :block/string
      normalize-kind))


(defn- enum-children
  [page-doc]
  (-> page-doc :block/properties (get enum-key) :block/children))


(defn- choice-entry
  [child]
  {:uid       (:block/uid child)
   :label     (:block/string child)
   :complete? (= "true" (some-> child :block/properties (get complete-key) :block/string str/trim))})


(defn property-kind-reactive
  [key]
  (-> (reactive/get-reactive-node-document [:node/title key])
      :block/properties (get kind-key) :block/string
      normalize-kind))


(defn choice-values-reactive
  "[{:uid :label :complete?}] in order, for a choice property."
  [key]
  (->> (enum-children (reactive/get-reactive-node-document [:node/title key]))
       (mapv choice-entry)))


(defn choice-values
  "Non-reactive choice-values-reactive."
  [db key]
  (let [enum-uid (-> (common-db/get-block-property-document db [:node/title key])
                     (get enum-key) :block/uid)]
    (when enum-uid
      (->> (common-db/get-block-document db [:block/uid enum-uid])
           :block/children
           (mapv choice-entry)))))


(defn complete-uid
  "Uid of the choice value marked complete, if any."
  [choices]
  (some #(when (:complete? %) (:uid %)) choices))


;; Value encoding and display


(defn strip
  [s open close]
  (when (and s (str/starts-with? s open) (str/ends-with? s close)
             (>= (count s) (+ (count open) (count close))))
    (subs s (count open) (- (count s) (count close)))))


(defn choice-ref
  [uid]
  (str "((" uid "))"))


(defn person-ref
  [display-name]
  (str "[[@" display-name "]]"))


(defn page-ref
  [title]
  (str "[[" title "]]"))


(defn choice-uid
  [raw]
  (strip (some-> raw str/trim) "((" "))"))


(defn person-name
  [raw]
  (strip (some-> raw str/trim) "[[@" "]]"))


(defn page-title
  [raw]
  (strip (some-> raw str/trim) "[[" "]]"))


(defn parse-date
  "A tick date from an ISO string, or nil."
  [raw]
  (try
    (some-> raw str/trim not-empty t/date)
    (catch :default _ nil)))


(defn parse-number
  [raw]
  (let [s (some-> raw str/trim)]
    (when (and (seq s) (re-matches #"-?\d+(\.\d+)?" s))
      (js/parseFloat s))))


(def ^:private short-date-format (t/formatter "MMM d, yyyy" dates/US-locale))


(defn format-date
  [raw]
  (if-let [d (parse-date raw)]
    (t/format short-date-format d)
    raw))


(defn display-value
  "Plain display label for a raw stored value. `choices` is only needed
  for choice properties."
  [kind raw choices]
  (when-not (str/blank? raw)
    (case kind
      "choice" (let [uid (choice-uid raw)]
                 (or (some #(when (= uid (:uid %)) (:label %)) choices) raw))
      "person" (or (person-name raw) raw)
      "page"   (or (page-title raw) raw)
      "date"   (format-date raw)
      raw)))


;; Query conditions


(def conditions
  "Ops each kind offers in a query's \"where\" clause, in menu order.
  :operand is what the value blank takes: nil (no value), :text, :choice,
  :person, :page, :date, :days or :number."
  {"text"   [{:op "contains"        :operand :text}
             {:op "is empty"        :operand nil}
             {:op "is not empty"    :operand nil}]
   "choice" [{:op "is"              :operand :choice}
             {:op "is not"          :operand :choice}
             {:op "is complete"     :operand nil}
             {:op "is not complete" :operand nil}
             {:op "is empty"        :operand nil}]
   "date"   [{:op "is before"       :operand :date}
             {:op "is after"        :operand :date}
             {:op "is within next"  :operand :days}
             {:op "is empty"        :operand nil}
             {:op "is not empty"    :operand nil}]
   "person" [{:op "is"              :operand :person}
             {:op "is not"          :operand :person}
             {:op "is empty"        :operand nil}]
   "page"   [{:op "is"              :operand :page}
             {:op "is not"          :operand :page}
             {:op "is empty"        :operand nil}]
   "number" [{:op "="               :operand :number}
             {:op "<"               :operand :number}
             {:op ">"               :operand :number}
             {:op "is empty"        :operand nil}]})


(def me-operand "me")


(defn ops-for-kind
  [kind]
  (mapv :op (get conditions kind)))


(defn operand-type
  [kind op]
  (some #(when (= op (:op %)) (:operand %)) (get conditions kind)))


(defn- same-person?
  [raw operand me]
  (let [who (if (= operand me-operand) me operand)]
    (and (some? who) (= (person-name raw) who))))


(defn matches?
  "Does stored value `raw` satisfy one condition? `operand` is the raw
  operand as stored on the query (a choice label, a person display name
  or \"me\", a page title, an ISO date, a day count or a number). `ctx`:
  :choices (for choice properties), :me (current user's display name),
  :today (a tick date, injectable for tests)."
  [kind op operand raw {:keys [choices me today]}]
  (let [blank? (str/blank? raw)
        today  (or today (t/today))]
    (case op
      "is empty"     blank?
      "is not empty" (not blank?)
      (case kind
        "text"   (case op
                   "contains" (and (not blank?) (str/includes? (str/lower-case raw) (str/lower-case (or operand ""))))
                   false)
        "choice" (let [uid      (choice-uid raw)
                       label    (some #(when (= uid (:uid %)) (:label %)) choices)
                       done-uid (complete-uid choices)]
                   (case op
                     "is"              (and (some? label) (= label operand))
                     "is not"          (not= label operand)
                     "is complete"     (and (some? done-uid) (= uid done-uid))
                     "is not complete" (not (and (some? done-uid) (= uid done-uid)))
                     false))
        "date"   (let [d (parse-date raw)]
                   (case op
                     "is before"      (boolean (and d (parse-date operand) (t/< d (parse-date operand))))
                     "is after"       (boolean (and d (parse-date operand) (t/> d (parse-date operand))))
                     "is within next" (let [n (parse-number operand)]
                                        (boolean (and d n (not (t/< d today))
                                                      (not (t/> d (t/>> today (t/new-period n :days)))))))
                     false))
        "person" (case op
                   "is"     (same-person? raw operand me)
                   "is not" (not (same-person? raw operand me))
                   false)
        "page"   (case op
                   "is"     (= (page-title raw) operand)
                   "is not" (not= (page-title raw) operand)
                   false)
        "number" (let [n (parse-number raw) m (parse-number operand)]
                   (boolean
                     (and n m
                          (case op
                            "=" (= n m)
                            "<" (< n m)
                            ">" (> n m)
                            false))))
        false))))
