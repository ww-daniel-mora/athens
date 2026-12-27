(ns athens.mentions-parser-test
  "The mentions and the parser agree about what is text."
  (:require
    [athens.lib.mentions.core :as mentions]
    [athens.parser :as parser]
    [clojure.string :as string]
    [clojure.test.check.clojure-test :refer [defspec]]
    [clojure.test.check.generators :as gen]
    [clojure.test.check.properties :as prop]))


(defn- not-text
  "What the parser takes for something else than text, without the links to Dragon."
  [text]
  (->> (parser/parse-to-ast text)
       (tree-seq coll? seq)
       (filter #(and (vector? %)
                     (#{:page-link :hashtag :block-ref :link :url-image :autolink :inline-pre-formatted
                        :fenced-code-block :component :latex} (first %))
                     (not= [:page-link {:from "[[Dragon]]"} "Dragon"] %)))))


(defspec links-are-put-into-what-the-parser-takes-for-text 300
  (prop/for-all [pieces (gen/vector (gen/elements ["dragon" "a dragon" "#dragon" "#a-dragon" "#dragon-dragon" "[[dragon b]]" "[a dragon](x)"
                                                   "[dragon](http://x \"dragon\")" "((dragon))" "`dragon`" "`a" "b`" "$$" "$" "{{dragon}}"
                                                   "**dragon**" "http://x/dragon" "\n" "(" ")" "\"" "<dragon>"])
                                    1 12)]
                ;; With a space between them: next to a word, a mark means something else
                ;; than next to a link.
                (let [text (string/join " " pieces)]
                  (= (not-text text) (not-text (mentions/link-mentions "Dragon" text))))))
