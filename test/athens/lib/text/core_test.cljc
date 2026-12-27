(ns athens.lib.text.core-test
  "What finding and replacing text promises."
  (:require
    [athens.lib.text.core :as text]
    [clojure.test         :refer [deftest is testing]]))


(deftest replacing-text
  (testing "puts the new piece in place of each old one"
    (is (= "one, two, one" (text/replace-text "1, two, 1" "1" "one")))
    (is (= "no match here" (text/replace-text "no match here" "other" "new"))))
  (testing "takes the old piece literally"
    (is (= "x abc x" (text/replace-text "a.c abc a.c" "a.c" "x")))
    (is (= "x aaa" (text/replace-text "(a+)* aaa" "(a+)*" "x")))
    (is (= "see that" (text/replace-text "see [[C++ (book)]]" "[[C++ (book)]]" "that"))))
  (testing "takes the new piece literally"
    (is (= "a $$x$$ $& $1 b" (text/replace-text "a ((u)) b" "((u))" "$$x$$ $& $1")))
    (is (= "a \\1 \\ b" (text/replace-text "a x b" "x" "\\1 \\")))))


(deftest splitting-a-text
  (testing "gives the pieces and the separators, in order"
    (is (= ["foo " "bar" " baz"] (text/split-on "foo bar baz" "bar")))
    (is (= ["a" ", " "b" ", " "c"] (text/split-on "a, b, c" ", "))))
  (testing "takes the separator literally"
    (is (= ["foo " "(bar)" " baz"] (text/split-on "foo (bar) baz" "(bar)")))
    (is (= ["abc " "a.c" ""] (text/split-on "abc a.c" "a.c"))))
  (testing "tells upper and lower case apart"
    (is (= ["Bar " "bar" ""] (text/split-on "Bar bar" "bar"))))
  (testing "gives empty pieces at the ends and between two separators"
    (is (= ["" "ab" "" "ab" ""] (text/split-on "abab" "ab")))
    (is (= ["" "ab" ""] (text/split-on "ab" "ab"))))
  (testing "gives the whole text when the separator is not in it"
    (is (= ["foo baz"] (text/split-on "foo baz" "bar")))
    (is (= [""] (text/split-on "" "bar")))))


(deftest escaping-for-a-regular-expression
  (testing "finds the text literally, inside a larger pattern"
    (doseq [written ["a.c" "a*" "a+" "a?" "a|b" "(a)" "[a]" "{2}" "^a" "a$" "\\d" "\\" "#a" "!a" "a&b" "100%" "a-b=c<d>:e" "Ünï 🐉"
                     "()*&^%$#![]{}+?.|\\"]]
      (is (= [(str "<<" written ">>") written]
             (re-find (re-pattern (str "<<(" (text/escape-regex written) ")>>")) (str "a <<" written ">> b")))
          written))
    (doseq [[written other] [["a.c" "abc"] ["a*" "aaa"] ["a+" "aa"] ["a|b" "a"] ["[a]" "a"] ["(a)" "a"] ["\\d" "1"]]]
      (is (nil? (re-find (re-pattern (text/escape-regex written)) other)) written))))
