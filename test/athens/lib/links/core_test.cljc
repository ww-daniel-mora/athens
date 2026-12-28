(ns athens.lib.links.core-test
  "What writing, reading and changing links promises."
  (:require
    [athens.lib.links.core :as links]
    [clojure.test          :refer [deftest is are testing]]))


(deftest writing-a-link-to-a-page
  (testing "gives the title between double square brackets"
    (is (= "[[Old Books]]" (links/page-link "Old Books")))
    (is (= "[[A [[B]] c]]" (links/page-link "A [[B]] c")))
    (is (= "[[]]" (links/page-link "")))))


(deftest writing-a-link-that-shows-a-name
  (testing "gives the name between square brackets before the link"
    (is (= "[the box][[Home server]]" (links/named-page-link "the box" "Home server")))
    (is (= "[home server][[Home server]]" (links/named-page-link "home server" "Home server"))))
  (testing "leaves out white space around the name"
    (is (= "[box][[Home server]]" (links/named-page-link " box " "Home server"))))
  (testing "gives a plain link for the title, and for a name that a link cannot show"
    (are [x] (= "[[Home server]]" (links/named-page-link x "Home server"))
      "Home server"
      ""
      " "
      "a [box"
      "box]"
      "the\nbox")))


(deftest reading-links-that-show-a-name
  (testing "gives the name and the title of each, in order"
    (is (= [{:name "the box" :title "Home server"} {:name "b2" :title "@Ada"} {:name "the box" :title "Home server"}]
           (links/named-links "[the box][[Home server]], [b2][[@Ada]]\nand [the box][[Home server]]"))))
  (testing "leaves out other links, and titles that have a link in them"
    (are [x] (= [] (links/named-links x))
      ""
      "[[Home server]]"
      "[the box] [[Home server]]"
      "[the box](https://example.com)"
      "[the box]((a1f3c9e20))"
      "[[A]][[B]]"
      "[a][[A [[B]] c]]")))


(deftest writing-a-reference-to-a-block
  (testing "gives the uid between double parentheses"
    (is (= "((a1f3c9e20))" (links/block-ref "a1f3c9e20")))))


(deftest reading-the-title-of-a-link
  (testing "gives the title of a text that is one link"
    (is (= "Old Books" (links/linked-title "[[Old Books]]")))
    (is (= "@Ada" (links/linked-title "[[@Ada]]")))
    (is (= "a]" (links/linked-title "[[a]]]")))
    (is (= " a " (links/linked-title "[[ a ]]"))))
  (testing "leaves out white space around the link"
    (is (= "Old Books" (links/linked-title "  [[Old Books]] \n"))))
  (testing "keeps the links that the title has"
    (is (= "A [[B]] c" (links/linked-title "[[A [[B]] c]]")))
    (is (= "[[B]]" (links/linked-title "[[[[B]]]]")))
    (is (= "A [[B [[C]]]] d" (links/linked-title "[[A [[B [[C]]]] d]]")))
    (is (= "[[B]] and [[C]]" (links/linked-title "[[[[B]] and [[C]]]]"))))
  (testing "keeps brackets that have no partner in the title"
    (is (= "@a]]b" (links/linked-title "[[@a]]b]]")))
    (is (= "a]]" (links/linked-title "[[a]]]]")))
    (is (= "a [[b" (links/linked-title "[[a [[b]]"))))
  (testing "gives an empty title for an empty link"
    (is (= "" (links/linked-title "[[]]"))))
  (testing "gives nil for two links"
    (are [x] (nil? (links/linked-title x))
      "[[A]] and [[B]]"
      "[[A]][[B]]"
      "[[A]] [[B [[C]]]]"
      "[[a]]b]] and [[C]]"))
  (testing "gives nil for a link with other text"
    (are [x] (nil? (links/linked-title x))
      "see [[A]]"
      "[[A]]."
      "[A]([[B]])"))
  (testing "gives nil for a tag, a reference and text that is no link"
    (are [x] (nil? (links/linked-title x))
      nil
      ""
      "A"
      "#A"
      "#[[A]]"
      "((A))"
      "[[A]"
      "[A]]"
      "[[]")))


(deftest reading-the-uid-of-a-reference
  (testing "gives the uid of a text that is one reference"
    (is (= "a1f3c9e20" (links/linked-uid "((a1f3c9e20))")))
    (is (= "a1f3c9e20" (links/linked-uid " ((a1f3c9e20))\n")))
    (is (= "" (links/linked-uid "(())"))))
  (testing "keeps parentheses that have no partner in the uid"
    (is (= "a1))b2" (links/linked-uid "((a1))b2))"))))
  (testing "gives nil for two references"
    (are [x] (nil? (links/linked-uid x))
      "((a)) and ((b))"
      "((a))((b))"))
  (testing "gives nil for anything else"
    (are [x] (nil? (links/linked-uid x))
      nil
      ""
      "a1f3c9e20"
      "[[a1f3c9e20]]"
      "see ((a1f3c9e20))"
      "((a1f3c9e20)")))


(deftest reading-a-title-or-the-text
  (testing "gives the title of a text that is one link"
    (is (= "Old Books" (links/title-or-text "[[Old Books]]")))
    (is (= "A [[B]] c" (links/title-or-text "[[A [[B]] c]]")))
    (is (= "" (links/title-or-text "[[]]"))))
  (testing "gives any other text as it is"
    (are [x] (= x (links/title-or-text x))
      nil
      ""
      "Old Books"
      " [[Old Books]] "
      "[[Old Books]]\n"
      "see [[A]]"
      "[[A]] and [[B]]"
      "#[[A]]"
      "((a1))")))


(deftest renaming-pages
  (testing "changes each link and tag to a page"
    (is (= "[[Tome]], #Tome and #[[Tome]], [[Tome]]"
           (links/rename-pages "[[Book]], #Book and #[[Book]], [[Book]]" {"Book" "Tome"}))))
  (testing "writes a tag in braces when the new name needs them"
    (is (= "#[[Old Tome]] then" (links/rename-pages "#Book then" {"Book" "Old Tome"}))))
  (testing "writes a tag in braces for a name with a parenthesis or a question mark"
    (is (= "#[[a(b)]] then #[[Who?]]"
           (links/rename-pages "#Book then #Pen" {"Book" "a(b)" "Pen" "Who?"}))))
  (testing "finds such a name in its braces and not as a plain tag"
    (is (= "#[[Tome]] [[Tome]] #a(b) then #[[Pen]] #Who?"
           (links/rename-pages "#[[a(b)]] [[a(b)]] #a(b) then #[[Who?]] #Who?"
                               {"a(b)" "Tome" "Who?" "Pen"}))))
  (testing "changes a tag that a sentence mark ends"
    (is (= "#Tome! #Tome?" (links/rename-pages "#Book! #Book?" {"Book" "Tome"}))))
  (testing "leaves other pages and plain text alone"
    (is (= "Book #Bookshelf [[Books]] ((Book))"
           (links/rename-pages "Book #Bookshelf [[Books]] ((Book))" {"Book" "Tome"}))))
  (testing "renames several pages, also one that is in the title of another"
    (is (= "[[Tome]] [[Shelf of Books]] #Pen"
           (links/rename-pages "[[Book]] [[Shelf of [[Book]]]] #Quill"
                               {"Book" "Tome" "Shelf of [[Book]]" "Shelf of Books" "Quill" "Pen"}))))
  (testing "lets two pages swap names"
    (is (= "[[B]] #[[A]] #B" (links/rename-pages "[[A]] #[[B]] #A" {"A" "B" "B" "A"}))))
  (testing "renames to a title that has a tag with the old one"
    (is (= "[[about #a]] #[[about #a]]" (links/rename-pages "[[a]] #a" {"a" "about #a"})))))


(deftest unlinking-a-page
  (testing "replaces each link and tag to it by its title"
    (is (= "Book, Book and Book. Book"
           (links/unlink "[[Book]], #Book and #[[Book]]. [[Book]]" "Book"))))
  (testing "keeps the sentence mark after a tag"
    (is (= "Book! Book?" (links/unlink "#Book! #Book?" "Book"))))
  (testing "leaves the name that a link to it shows"
    (is (= "read it, then this one and [it][[Pen]]"
           (links/unlink "read [it][[Book]], then [this one][[Book]] and [it][[Pen]]" "Book"))))
  (testing "leaves other pages alone"
    (is (= "#Bookshelf [[Books]] #[[Pen]] ((Book))"
           (links/unlink "#Bookshelf [[Books]] #[[Pen]] ((Book))" "Book")))))


(deftest replacing-references-to-blocks
  (testing "puts in what the function gives for each uid"
    (is (= "<a1> and <b2>, <a1>"
           (links/replace-block-refs "((a1)) and ((b2)), ((a1))" #(str "<" % ">")))))
  (testing "takes what the function gives literally"
    (is (= "$& $1 \\" (links/replace-block-refs "((a1))" (constantly "$& $1 \\")))))
  (testing "keeps a reference for which the function gives it back"
    (is (= "((a1)) gone" (links/replace-block-refs "((a1)) ((b2))" #(if (= "a1" %) (links/block-ref %) "gone")))))
  (testing "finds a reference inside other parentheses"
    (is (= "(x)" (links/replace-block-refs "(((a1)))" (constantly "x")))))
  (testing "leaves other text alone"
    (are [x] (= x (links/replace-block-refs x (constantly "x")))
      ""
      "[[a1]] (a1) (()) ((a(1)))")))
