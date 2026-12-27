(ns athens.lib.mentions.core-test
  "What finding and linking mentions of a page promises."
  (:require
    [athens.lib.mentions.core :as mentions]
    [clojure.string           :as string]
    [clojure.test             :refer [deftest is are testing]]))


(defn- now
  "Milliseconds, to see how long something takes."
  []
  #?(:clj (System/currentTimeMillis) :cljs (js/Date.now)))


(deftest asking-about-a-mention
  (testing "finds the title in a text"
    (are [x] (mentions/mentions? "foo bar" x)
      "foo bar"
      "foo bar baz"
      "baz foo bar"))
  (testing "takes upper and lower case for the same"
    (is (mentions/mentions? "foo bar" "Foo Bar"))
    (is (mentions/mentions? "Foo Bar" "foo bar")))
  (testing "takes the title literally"
    (is (mentions/mentions? "C++ (book)" "the c++ (book)"))
    (is (not (mentions/mentions? "a.c" "abc"))))
  (testing "also finds the title inside a longer word"
    (is (mentions/mentions? "dragon" "dragonfly")))
  (testing "finds nothing in a text without the title"
    (is (not (mentions/mentions? "foo bar" "foo and bar")))
    (is (not (mentions/mentions? "foo bar" ""))))
  (testing "does not count links and tags"
    (are [x] (not (mentions/mentions? "foo bar" x))
      "[[foo bar]]"
      "[[Foo Bar]]"
      "#[[foo bar]]"
      "#foo bar"))
  (testing "finds a mention beside a link"
    (is (mentions/mentions? "foo bar" "[[foo bar]] and foo bar"))))


(deftest linking-mentions
  (testing "puts a link at each mention and leaves the rest as it was"
    (is (= "[[foo bar]] and [[foo bar]], #foo bar" (mentions/link-mentions "foo bar" "[[foo bar]] and Foo Bar, #foo bar")))
    (is (= "[[dragon]], [[dragon]]fly\n  [[dragon]]." (mentions/link-mentions "dragon" "dragon, dragonfly\n  dragon."))))
  (testing "writes the title as given"
    (is (= "the [[C++ (book)]]" (mentions/link-mentions "C++ (book)" "the c++ (book)")))
    (is (= "our [[$1 $& \\ plan]] here" (mentions/link-mentions "$1 $& \\ plan" "our $1 $& \\ plan here"))))
  (testing "gives the text as it was when it has no mention"
    (doseq [text ["" "nothing here" "[[Dragon]] {{[[query]]: {and: [[a]]}}}"]]
      (is (= text (mentions/link-mentions "Dragon" text))))))


(deftest places-that-do-not-count
  (testing "links, addresses and code"
    (doseq [text ["[[Dragon Lair]]" "#[[Red Dragon]]" "[[The [[Red Dragon]] and more]]" "#dragonfly"
                  "http://x/dragon.png" "((dragon))" "[dragon](http://x)" "![a dragon](/dragon.png)"
                  "`dragon`" "```\na dragon\n```" "{{dragon}}" "{{[[query]]: {and: [[a]] {or: dragon}} dragon }}"
                  "{{[[query]]: {and: {not: [[a]]} {not: [[b]]} {not: [[c]]} dragon}}}" "{{a {b {c {d {e dragon}}}}}}" "{{{dragon}}}" "{{a {{b}} dragon}}" "$$dragon$$" "#dragon-dragon" "`a\ndragon`"
                  "$$a $ dragon$$" "[dragon](http://x/a_(b) \"dragon\")" "[a [dragon](x)" "[dragon]((abc))"
                  "bob@dragon.com" "www.dragon.com" "<dragon>"]]
      (is (not (mentions/mentions? "Dragon" text)))
      (is (= (str text " [[Dragon]] " text) (mentions/link-mentions "Dragon" (str text " dragon " text))))))
  (testing "a tag that has the title twice, and code without an end"
    (is (= "#test-test2" (mentions/link-mentions "test" "#test-test2")))
    (is (= "[[Dragon]] ```\na dragon" (mentions/link-mentions "Dragon" "dragon ```\na dragon"))))
  (testing "$$ with a space after it, which is text"
    (is (= "$$ `a $$ dragon b` [[Dragon]]" (mentions/link-mentions "Dragon" "$$ `a $$ dragon b` dragon")))
    (is (= "$$dragon$$ [[Dragon]]" (mentions/link-mentions "Dragon" "$$dragon$$ dragon"))))
  (testing "brackets that are not a link"
    (is (= "[[ [[Dragon]] [x] (y)" (mentions/link-mentions "Dragon" "[[ dragon [x] (y)"))))
  (testing "count braces that are not a component as text"
    (doseq [[before after] [["{" "}"] ["{ {" "} }"] ["{{" ""] ["" "}}"] ["{{a\n" "}}"] ["{{a} " "}"] ["{{a}} {" "} {{b {c}}}"]]]
      (is (= (str before "[[Dragon]]" after) (mentions/link-mentions "Dragon" (str before "dragon" after))))))
  (testing "do not count in a component with many braces, in each other and side by side"
    (let [group (fn [text] (string/join (repeat 20 (str "{" text "}"))))]
      (doseq [text [(group (group (group "dragon"))) (str (string/join (repeat 5000 "{")) "dragon" (string/join (repeat 5000 "}")))]
              :let [text (str "{{" text "}}")]]
        (is (= (str text " [[Dragon]]") (mentions/link-mentions "Dragon" (str text " dragon")))))))
  (testing "keeps the characters that stand in for braces inside"
    (is (= "\ufdd0 [[Dragon]] {{a}}" (mentions/link-mentions "Dragon" "\ufdd0 dragon {{a}}")))
    (is (= "\ufdd0 [[Dragon]] {{a {b}}}" (mentions/link-mentions "Dragon" "\ufdd0 dragon {{a {b}}}")))
    (is (= "\ufdd1 [[Dragon]] {{a {b}}}" (mentions/link-mentions "Dragon" "\ufdd1 dragon {{a {b}}}"))))
  (testing "rare forms that do count"
    (are [text linked] (= linked (mentions/link-mentions "dragon" text))
      "[dragon](my page)" "[[[dragon]]](my page)"
      "[a\ndragon](x)"    "[a\n[[dragon]]](x)"
      "a [dragon\\]](x)"  "a [[[dragon]]\\]](x)"
      "{{a { dragon}}"    "{{a { [[dragon]]}}")))


(deftest pages-named-after-an-address
  (testing "a page named after an address, by the whole of it"
    (doseq [title ["bob@dragon.com" "www.dragon.com" "a@b.c"]
            [before after] [["" ""] ["ask " " now"] ["(" ")"] ["is it " "?"] ["ask " "."] ["" ": hi"]]]
      (is (mentions/mentions? title (str before title after)))
      (is (= (str before "[[" title "]]" after) (mentions/link-mentions title (str before title after))))))
  (testing "not by a part of it"
    (doseq [[title text] [["bob" "bob@dragon.com"] ["www" "www.dragon.com"] ["www.dragon.com" "www.dragon.com/lair"]
                          ["bob@dragon.com" "bob@dragon.com.au"] ["www.dragon.com" "www.dragon.com?page=2"] ["www.dragon.com" "www.dragon.com#lair"]
                          ["www.dragon.com" "www.dragon.com:80"] ["bob@dragon.com" "jim.bob@dragon.com"]
                          ["http://dragon.com" "see http://dragon.com now"]]]
      (is (not (mentions/mentions? title text)))
      (is (= text (mentions/link-mentions title text))))))


(deftest mentions-in-long-texts
  (testing "after a long piece of each kind"
    (doseq [[start again end] [["a@" "a." ""] ["www." "a." ""] ["http://" "a." ""] ["#" "a." ""] ["<" "a." ">"] ["((" "a." "))"]
                               ["[[" "a " "]]"] ["[[" "[a] " "]]"] ["[[" "[[a]] " "]]"] ["`" "a " "`"] ["`" "a` " "`"] ["```" "a\n" "```"]
                               ["$$" "a$ " "$$"] ["{{" "a " "}}"] ["[a](" "a." ")"] ["[a](" "(a)" ")"] ["[a](x \"" "a " "\")"] ["[" "a " "](x)"]]
            :let              [text (str start (string/join (repeat 5000 again)) end)]]
      (is (mentions/mentions? "Dragon" (str "dragon " text)) (str start again end))
      (is (string/ends-with? (mentions/link-mentions "Dragon" (str text " a dragon")) " a [[Dragon]]") (str start again end))))
  (testing "after very many brackets"
    (let [text (apply str "[[" (repeat 20000 "word [x] "))]
      (is (= (str text "[[Dragon]]") (mentions/link-mentions "Dragon" (str text "dragon"))))))
  (testing "after a very long word, without delay"
    (let [text  (apply str (repeat 100000 "ab"))
          start (now)]
      (is (= (str text " [[Dragon]]") (mentions/link-mentions "Dragon" (str text " dragon"))))
      (is (> 2000 (- (now) start))))))
