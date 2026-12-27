(ns athens.patterns
  (:require
    [clojure.string :as string]))


(defn replace-text
  "The text with `to` wherever it has `from`. In a browser, `string/replace` gives $$ and
  $& in `to` another meaning."
  [text from to]
  (string/replace text from #?(:clj to :cljs (constantly to))))


(defn date-block-string
  [str]
  (re-find #"\b(?:January|February|March|April|May|June|July|August|September|October|November|December)\s\d{1,2}(?:st|nd|rd|th),\s\d{4}\b" str))


(def ordinal->number
  {"1st"  "1"
   "2nd"  "2"
   "3rd"  "3"
   "4th"  "4"
   "5th"  "5"
   "6th"  "6"
   "7th"  "7"
   "8th"  "8"
   "9th"  "9"
   "10th" "10"
   "11th" "11"
   "12th" "12"
   "13th" "13"
   "14th" "14"
   "15th" "15"
   "16th" "16"
   "17th" "17"
   "18th" "18"
   "19th" "19"
   "20th" "20"
   "21st" "21"
   "22nd" "22"
   "23rd" "23"
   "24th" "24"
   "25th" "25"
   "26th" "26"
   "27th" "27"
   "28th" "28"
   "29th" "29"
   "30th" "30"
   "31st" "31"})


(defn replace-roam-date
  [string]
  (string/replace string #"\d?\d(?:st|nd|rd|th)" #(or (ordinal->number %) %)))


;; https://stackoverflow.com/a/11672480
(def regex-esc-char-map
  (let [esc-chars "()*&^%$#![]{}+?.|\\"]
    (zipmap esc-chars
            (map #(str "\\" %) esc-chars))))


;; TODO: consider https://clojuredocs.org/clojure.string/re-quote-replacement if this causes problems.
(defn escape-str
  "Take a string and escape all regex special characters in it"
  [str]
  (string/escape str regex-esc-char-map))


(def ^:private left-alone
  "What a link cannot be put into: links, whatever they are to, and code. As regular
  expressions. They cover the usual forms of the grammar in `athens.parser.impl`. The parser
  knows more: a name before `[[`, a line break or an escaped bracket in the text of a link,
  a space in its address, spaces in a block ref, and in a component a brace without the
  other one. For the text of `hide-braces`."
  (let [text    "[^\\[\\]\\n]*"
        within  (fn [inner] (str "\\[\\[" text "(?:(?:" inner "\\[(?!\\[)|\\](?!\\]))" text "){0,20}\\]\\]"))
        ;; The title of a page can have links in it, and they can too. Not without limit:
        ;; Java's matcher goes one call deeper for each.
        link    (-> "" within (str "|") within (str "|") within)]
    ["```[\\s\\S]*?(?:```|$)"
     "`[^`]+(?:\\B`(?=\\s)[^`]*){0,20}`(?!\\w)"
     link
     "\\(\\([^\\s()]+\\)\\)"
     ;; To an address, which can have brackets in it, and with a title or not.
     (str "\\[[^\\]\\n]{0,1000}\\]\\([^()\\s]*(?:\\([^()\\s]*\\)[^()\\s]*){0,20}(?: (?:\"[^\"\\n]*\"|'[^'\\n]*'|\\([^()\\n]*\\)))?\\)")
     ;; Not a scheme of any length: it would be tried from each letter of a long word.
     "[a-z][a-z0-9+.-]{0,20}://[^\\s\\[\\]]+"
     "<[^<>\\s]+>"
     "\\{\\{[^{}\\n]*\\}\\}"
     ;; Not `$$` with a space after it, which is text.
     "\\$\\$(?!\\s)[\\s\\S]+?\\$\\$(?!\\w)"
     ;; What the parser takes for a tag.
     "#[^\\s+!@#$%^&*()?\";:\\[\\]]+"]))


(def ^:private hidden
  "Characters that Unicode keeps free for use inside a program, in place of braces."
  {"{" "\ufdd0", "}" "\ufdd1"})


(defn- brace-pairs
  "The places of the braces in a text that belong together, as a map from the first to the
  second. Not over a line break."
  [text]
  (loop [i 0, open (), pairs {}]
    (if (= i (count text))
      pairs
      (case (subs text i (inc i))
        "{"  (recur (inc i) (conj open i) pairs)
        "}"  (recur (inc i) (rest open) (cond-> pairs (seq open) (assoc (first open) i)))
        "\n" (recur (inc i) () pairs)
        (recur (inc i) open pairs)))))


(defn- hide-braces
  "The text with other characters for the braces in a component, as in
  {{[[query]]: {and: [[a]]}}}. No regular expression can find the end of one with braces
  in it, to any depth. A text that has these characters itself stays as it is."
  [text]
  (if (or (not (string/includes? text "{{")) (some #(string/includes? text %) (vals hidden)))
    text
    (let [pairs (brace-pairs text)]
      (loop [i 0, end nil, parts []]
        (if (= i (count text))
          (string/join parts)
          (let [c        (subs text i (inc i))
                ;; Where a component ends that starts here.
                last-one (when (and (nil? end) (pairs i) (= (pairs (inc i)) (dec (pairs i)))) (pairs i))]
            (cond
              last-one                     (recur (+ i 2) last-one (conj parts "{{"))
              (and end (= i (dec end)))    (recur (inc end) nil (conj parts "}}"))
              :else                        (recur (inc i) end (conj parts (if end (get hidden c c) c))))))))))


(def ^:private bare-addresses
  "Addresses that are plain text for the parser. A link in the middle would break them."
  ["www\\.[^\\s\\[\\]]+"
   "[\\w.+-]{1,64}@[\\w-]+\\.[\\w.-]+"])


(defn- link-or-mention
  "Finds a title in a text. The first group is there only when the title is not in a link."
  [title]
  ;; A lookbehind could say this too, but older Safaris do not have it. This is
  ;; https://www.rexegg.com/regex-best-trick.html: what is to be left alone is found
  ;; first, outside the group.
  (let [t         (escape-str title)
        ;; A page can be called after an address. Then all of the address is the mention.
        addresses (map #(str "(?!" t "(?![\\w@/-]|[.?#:]\\w))" %) bare-addresses)]
    (re-pattern (str "(?i)" (string/join "|" (concat left-alone addresses)) "|#" t "|(" t ")"))))


(defn contains-unlinked?
  "Returns true if string contains title unlinked (e.g. not as #title or [[title]])."
  [title string]
  (and (string/includes? (string/lower-case string) (string/lower-case title))
       (boolean (some second (re-seq (link-or-mention title) (hide-braces string))))))


(defn link-mentions
  "Returns string with a link in each place where it has title without one."
  [title string]
  (let [text   (hide-braces string)
        linked (string/replace text (link-or-mention title) (fn [[found mention]] (if mention (str "[[" title "]]") found)))]
    (if (= text string)
      linked
      (reduce-kv #(string/replace %1 %3 %2) linked hidden))))


(defn re-case-insensitive
  "More options here https://clojuredocs.org/clojure.core/re-pattern"
  [query]
  (re-pattern (str "(?i)" (escape-str query))))


(defn split-on
  "Splits string whenever value is encountered. Returns all substrings including value."
  [s value]
  (loop [last-idx       0
         word-start-idx (string/index-of s value)
         ret            []]
    (if word-start-idx
      (let [word-end-idx' (+ word-start-idx (count value))]
        (recur word-end-idx'
               (string/index-of s value word-end-idx')
               (-> ret
                   (conj (subs s last-idx word-start-idx))
                   (conj (subs s word-start-idx word-end-idx')))))
      (conj ret (subs s last-idx)))))
