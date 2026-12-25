(ns athens.common-events.atomic-ops.page-mentions-test
  "What happens to text that mentions a page when that page is renamed, merged
  or removed."
  (:require
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [clojure.test                         :refer [deftest are]]
    [datascript.core                      :as d]))


(defn- after
  "The text of a block that said `text`, and the titles of all pages, after `op`."
  [text op]
  (let [conn (common-db/create-conn)]
    (doseq [op [(atomic-ops/make-page-new-op "a")
                (atomic-ops/make-page-new-op "apple")
                (atomic-ops/make-page-new-op "Notes")
                (atomic-ops/make-block-new-op "block" {:page/title "Notes" :relation :first})
                (atomic-ops/make-block-save-op "block" text)
                op]]
      (atomic-resolver/resolve-transact! conn (common-events/build-atomic-event op)))
    [(:block/string (common-db/get-block @conn [:block/uid "block"]))
     (set (d/q '[:find [?title ...] :where [_ :node/title ?title]] @conn))]))


(deftest renaming-a-page-changes-only-mentions-of-that-page
  (are [new-title before expected]
       (= [expected #{new-title "apple" "Notes"}]
          (after before (atomic-ops/make-page-rename-op "a" new-title)))
    "b"   "#a and [[a]] and #[[a]]" "#b and [[b]] and #[[b]]"
    "b"   "#a #apple [[apple]]"     "#b #apple [[apple]]"
    "b c" "#a"                      "#[[b c]]"
    "b+c" "#a"                      "#[[b+c]]"
    "$1"  "#a [[a]]"                "#[[$1]] [[$1]]"))


(deftest merging-a-page-changes-only-mentions-of-that-page
  (are [before expected]
       (= [expected #{"apple" "Notes"}]
          (after before (atomic-ops/make-page-merge-op "a" "Notes")))
    "#a #apple" "#Notes #apple"))


(deftest removing-a-page-leaves-its-name-as-plain-text
  (are [before expected]
       (= [expected #{"apple" "Notes"}]
          (after before (atomic-ops/make-page-remove-op "a")))
    "see [[a]]"      "see a"
    "see #[[a]]"     "see a"
    "see #a"         "see a"
    "see #a #apple"  "see a #apple"))
