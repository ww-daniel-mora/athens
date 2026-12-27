(ns athens.patterns-test
  (:require
    [athens.common.utils :as utils]
    [athens.parser :as parser]
    [athens.patterns :as patterns]
    [clojure.string :as string]
    [clojure.test :refer [deftest is are testing]]
    [clojure.test.check.clojure-test :refer [defspec]]
    [clojure.test.check.generators :as gen]
    [clojure.test.check.properties :as prop]))


(deftest contains-unlinked?
  ;; matches
  (are [x] (patterns/contains-unlinked? "foo bar" x)
    "foo bar"
    "Foo Bar"
    "foo bar baz"
    "baz foo bar")

  ;; does not match
  (are [x] (not (patterns/contains-unlinked? "foo bar" x))
    "[[foo bar]]"
    "[[Foo Bar]]"
    "#[[foo bar]]"
    "#foo bar")
  (is (patterns/contains-unlinked? "foo bar" "[[foo bar]] and foo bar"))
  (is (patterns/contains-unlinked? "C++ (book)" "the c++ (book)")))


(deftest link-mentions
  (is (= "[[foo bar]] and [[foo bar]], #foo bar" (patterns/link-mentions "foo bar" "[[foo bar]] and Foo Bar, #foo bar")))
  (is (= "the [[C++ (book)]]" (patterns/link-mentions "C++ (book)" "the c++ (book)")))
  (testing "leaves alone what a link cannot be in"
    (doseq [text ["[[Dragon Lair]]" "#[[Red Dragon]]" "[[The [[Red Dragon]] and more]]" "#dragonfly"
                  "http://x/dragon.png" "((dragon))" "[dragon](http://x)" "![a dragon](/dragon.png)"
                  "`dragon`" "```\na dragon\n```" "{{dragon}}" "{{[[query]]: {and: [[a]] {or: dragon}} dragon }}"
                  "{{[[query]]: {and: {not: [[a]]} {not: [[b]]} {not: [[c]]} dragon}}}" "{{a {b {c {d {e dragon}}}}}}" "{{{dragon}}}" "$$dragon$$" "#dragon-dragon" "`a\ndragon`"
                  "$$a $ dragon$$" "[dragon](http://x/a_(b) \"dragon\")" "[a [dragon](x)" "[dragon]((abc))"
                  "bob@dragon.com" "www.dragon.com" "<dragon>"]]
      (is (not (patterns/contains-unlinked? "Dragon" text)))
      (is (= (str text " [[Dragon]] " text) (patterns/link-mentions "Dragon" (str text " dragon " text))))))
  (testing "also in a tag that has the title twice, and in code without an end"
    (is (= "#test-test2" (patterns/link-mentions "test" "#test-test2")))
    (is (= "[[Dragon]] ```\na dragon" (patterns/link-mentions "Dragon" "dragon ```\na dragon"))))
  (testing "takes two dollars before a space for text, and what comes later for what it is"
    (is (= "$$ `a $$ dragon b` [[Dragon]]" (patterns/link-mentions "Dragon" "$$ `a $$ dragon b` dragon")))
    (is (= "$$dragon$$ [[Dragon]]" (patterns/link-mentions "Dragon" "$$dragon$$ dragon"))))
  (testing "takes brackets that are not a link for text"
    (is (= "[[ [[Dragon]] [x] (y)" (patterns/link-mentions "Dragon" "[[ dragon [x] (y)"))))
  (testing "a page that is called after an address"
    (doseq [title ["bob@dragon.com" "www.dragon.com" "a@b.c"]
            [before after] [["" ""] ["ask " " now"] ["(" ")"] ["is it " "?"] ["ask " "."] ["" ": hi"]]]
      (is (patterns/contains-unlinked? title (str before title after)))
      (is (= (str before "[[" title "]]" after) (patterns/link-mentions title (str before title after))))))
  (testing "a part of an address is not a mention"
    (doseq [[title text] [["bob" "bob@dragon.com"] ["www" "www.dragon.com"] ["www.dragon.com" "www.dragon.com/lair"]
                          ["bob@dragon.com" "bob@dragon.com.au"] ["bob@dragon.com" "jim.bob@dragon.com"]]]
      (is (not (patterns/contains-unlinked? title text)))
      (is (= text (patterns/link-mentions title text)))))
  (testing "a long text of each kind"
    (doseq [[start again end] [["a@" "a." ""] ["www." "a." ""] ["http://" "a." ""] ["#" "a." ""] ["<" "a." ">"] ["((" "a." "))"]
                               ["[[" "a " "]]"] ["[[" "[a] " "]]"] ["[[" "[[a]] " "]]"] ["`" "a " "`"] ["`" "a` " "`"] ["```" "a\n" "```"]
                               ["$$" "a$ " "$$"] ["{{" "a " "}}"] ["[a](" "a." ")"] ["[a](" "(a)" ")"] ["[a](x \"" "a " "\")"] ["[" "a " "](x)"]]
            :let              [text (str start (string/join (repeat 5000 again)) end)]]
      (is (patterns/contains-unlinked? "Dragon" (str "dragon " text)) (str start again end))
      (is (string/ends-with? (patterns/link-mentions "Dragon" (str text " a dragon")) " a [[Dragon]]") (str start again end))))
  (testing "many braces, in each other and side by side"
    (let [group (fn [text] (string/join (repeat 20 (str "{" text "}"))))]
      (doseq [text [(group (group (group "dragon"))) (str (string/join (repeat 5000 "{")) "dragon" (string/join (repeat 5000 "}")))]
              :let [text (str "{{" text "}}")]]
        (is (= (str text " [[Dragon]]") (patterns/link-mentions "Dragon" (str text " dragon")))))))
  (testing "the characters that stand in for braces"
    (is (= "\ufdd0 [[Dragon]] {{a}}" (patterns/link-mentions "Dragon" "\ufdd0 dragon {{a}}"))))
  (testing "braces that are not a component"
    (doseq [[before after] [["{" "}"] ["{ {" "} }"] ["{{" ""] ["" "}}"] ["{{a\n" "}}"] ["{{a} " "}"] ["{{a}} {" "} {{b {c}}}"]]]
      (is (= (str before "[[Dragon]]" after) (patterns/link-mentions "Dragon" (str before "dragon" after))))))
  (testing "a long text"
    (let [text (apply str "[[" (repeat 20000 "word [x] "))]
      (is (= (str text "[[Dragon]]") (patterns/link-mentions "Dragon" (str text "dragon"))))))
  (testing "a long word"
    (let [text  (apply str (repeat 100000 "ab"))
          start (utils/now-ms)]
      (is (= (str text " [[Dragon]]") (patterns/link-mentions "Dragon" (str text " dragon"))))
      (is (> 2000 (- (utils/now-ms) start))))))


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
                  (= (not-text text) (not-text (patterns/link-mentions "Dragon" text))))))


(deftest replace-text
  (testing "writes the text as it is"
    (is (= "a $$x$$ $& $1 b" (patterns/replace-text "a ((u)) b" "((u))" "$$x$$ $& $1")))))


(deftest replace-roam-date
  ;; matches
  (are [x y] (= (patterns/replace-roam-date x) y)
    "February 1st, 2021"  "February 1, 2021"
    "February 2nd, 2021"  "February 2, 2021"
    "February 3rd, 2021"  "February 3, 2021"
    "February 4th, 2021"  "February 4, 2021"
    "February 5th, 2021"  "February 5, 2021"
    "February 6th, 2021"  "February 6, 2021"
    "February 7th, 2021"  "February 7, 2021"
    "February 8th, 2021"  "February 8, 2021"
    "February 9th, 2021"  "February 9, 2021"
    "January 10th, 2020"  "January 10, 2020"
    "February 11th, 2020"  "February 11, 2020"
    "March 12th, 2020"     "March 12, 2020"
    "April 13th, 2020"     "April 13, 2020"
    "May 14th, 2020"       "May 14, 2020"
    "June 15th, 2020"      "June 15, 2020"
    "July 16th, 2020"      "July 16, 2020"
    "August 17th, 2020"    "August 17, 2020"
    "September 18th, 2020" "September 18, 2020"
    "October 19th, 2020"   "October 19, 2020"
    "November 20th, 2020"  "November 20, 2020"
    "December 21st, 2021"  "December 21, 2021"
    "November 22nd, 2021"  "November 22, 2021"
    "November 23rd, 2021"  "November 23, 2021"
    "November 24th, 2021"  "November 24, 2021"
    "November 25th, 2021"  "November 25, 2021"
    "November 26th, 2021"  "November 26, 2021"
    "November 27th, 2021"  "November 27, 2021"
    "November 28th, 2021"  "November 28, 2021"
    "November 29th, 2021"  "November 29, 2021"
    "November 30th, 2021"  "November 30, 2021"
    "November 31st, 2021"  "November 31, 2021")

  ;; does not match
  (are [x] (= x (patterns/replace-roam-date x))
    "February 1th, 2021"
    "February 2th, 2021"
    "February 3st, 2021"
    "February 3nd, 2021"
    "November 21rd, 2021"
    "November 21nd, 2021"
    "November 22rd, 2021"
    "November 22st, 2021"
    "February 11st, 2021"
    "February 12nd, 2021"
    "February 13rd, 2021"))


(deftest highlight
  (is (= ["foo " "bar" " baz"] (patterns/split-on "foo bar baz" "bar")))
  (is (= ["foo " "(bar)" " baz"] (patterns/split-on "foo (bar) baz" "(bar)"))))
