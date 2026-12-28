(ns athens.lib.mentions.core
  "Finds where a text names a page without a link to it, and links those places."
  (:require
    [athens.lib.links.core :as links]
    [athens.lib.text.core :as text]
    [clojure.string :as string]))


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
  (let [t         (text/escape-regex title)
        ;; A page can be called after an address. Then all of the address is the mention.
        addresses (map #(str "(?!" t "(?![\\w@/-]|[.?#:]\\w))" %) bare-addresses)]
    (re-pattern (str "(?i)" (string/join "|" (concat left-alone addresses)) "|#" t "|(" t ")"))))


(defn mentions?
  "Checks whether the text names the page outside a link.

  - Upper and lower case are the same. On the server this holds for A to Z only.
  - The title is taken literally. It also counts inside a longer word.
  - These places do not count: links, tags, block references, addresses, code,
    components, and LaTeX.
  - A few rare forms of them do count: a link with a line break or an escaped
    bracket in its text, or a space in its address, and a component with a brace
    that has no partner.
  - A page can be named after an email address or one that starts with `www.`.
    Then that whole address is a mention."
  [title text]
  (and (string/includes? (string/lower-case text) (string/lower-case title))
       (boolean (some second (re-seq (link-or-mention title) (hide-braces text))))))


(defn link-mentions
  "Returns the text with a link at each place where `mentions?` finds the page.

  The link has the title as you give it, also when the text writes it in another
  case. The rest of the text stays as it was."
  [title text]
  (let [hidden-text (hide-braces text)
        linked      (string/replace hidden-text (link-or-mention title) (fn [[found mention]] (if mention (links/page-link title) found)))]
    (if (= hidden-text text)
      linked
      (reduce-kv #(string/replace %1 %3 %2) linked hidden))))
