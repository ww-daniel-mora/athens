(ns athens.lib.links.core
  "Writes, reads and changes the links of a text.

  - `[[title]]` is a link to a page.
  - `[name][[title]]` is a link to a page that shows the name.
  - `#title` and `#[[title]]` are tags, which also link to a page.
  - `((uid))` is a reference to a block."
  (:require
    [athens.lib.text.core :as text]
    [clojure.string :as string]))


(defn page-link
  "Returns the link to the page with this title."
  [title]
  (str "[[" title "]]"))


(defn named-page-link
  "Returns the link to the page with this title that shows `name`. It is a plain link when
  the name is the title, or has a square bracket or a line break in it, which a link cannot
  show."
  [name title]
  (if (or (= name title) (string/blank? name) (re-find #"[\[\]\n]" name))
    (page-link title)
    (str "[" (string/trim name) "]" (page-link title))))


(def ^:private named-link #"\[([^\[\]\n]+)\]\[\[([^\[\]\n]+)\]\]")


(defn named-links
  "Returns each link of the text that shows a name for its page, as a map with the `:name`
  and the `:title`, in the order of the text. Links to a page whose title has a link in it
  are left out. Links in code are not."
  [text]
  (for [[_ name title] (re-seq named-link text)]
    {:name name :title title}))


(defn block-ref
  "Returns the reference to the block with this uid."
  [uid]
  (str "((" uid "))"))


(defn- enclosed
  "What is between `open` and `close`, when the text, without the white space around it,
  starts with the one and ends with the other. Returns nil when a `close` that pairs with
  the first `open` has another `open` after it, as in two links. Any other `close` or
  `open` without a partner is part of what is between."
  [s open close]
  (when (string? s)
    (let [s (string/trim s)]
      (when (and (<= (+ (count open) (count close)) (count s))
                 (string/starts-with? s open)
                 (string/ends-with? s close))
        (let [inner (subs s (count open) (- (count s) (count close)))]
          (loop [i 0, depth 0]
            (cond
              (<= (count inner) i) inner
              (= open (subs inner i (min (count inner) (+ i (count open))))) (recur (+ i (count open)) (inc depth))
              (= close (subs inner i (min (count inner) (+ i (count close))))) (cond
                                                                                 (pos? depth)                                   (recur (+ i (count close)) (dec depth))
                                                                                 (not (string/index-of inner open (+ i (count close)))) inner)
              :else (recur (inc i) depth))))))))


(defn linked-title
  "Returns the title of the page, when the text is one link to a page and nothing else
  but white space around it. Returns nil for any other text, so also for a tag and for
  `[[A]] and [[B]]`.

  A title can have links in it: `[[A [[B]] c]]` gives `A [[B]] c`. It can also have
  brackets without a partner: `[[@a]]b]]` gives `@a]]b`. `[[]]` gives an empty title."
  [text]
  (enclosed text "[[" "]]"))


(defn linked-uid
  "Returns the uid of the block, when the text is one reference to a block and nothing
  else but white space around it. Returns nil for any other text, so also for
  `((a)) and ((b))`. Parentheses without a partner stay in the uid: `((a))b))` gives
  `a))b`. `(())` gives an empty uid."
  [text]
  (enclosed text "((" "))"))


(defn title-or-text
  "Returns the title of the page, when the text is one link to a page with nothing around
  it, not even white space. Returns any other text as it is, and nil for nil."
  [text]
  (let [title (linked-title text)]
    (if (and title (= text (page-link title)))
      title
      text)))


(defn- replace-tags
  "Replaces each #tag in text with what f gives for its name. A name ends where
  the parser says it does (hashtag-naked in athens.parser.impl), so #a is not
  found inside #apple."
  [text f]
  (string/replace text #"#([^ +!@#$%^&*()?\";:\]\[]+)" (fn [[_ title]] (f title))))


(defn- tag
  "The shortest way to write `title` as a tag that the parser reads back whole."
  [title]
  (if (re-matches #"[^ +!@#$%^&*()?\";:\]\[]+" title)
    (str "#" title)
    (str "#" (page-link title))))


(defn- rename-one
  [text old-title new-title]
  (-> text
      (text/replace-text (page-link old-title) (page-link new-title))
      (replace-tags #(if (= old-title %) (tag new-title) (str "#" %)))))


(defn rename-pages
  "Returns the text with each page called by its new name in its links and tags.

  `names` is a map from the old title of each page to its new one. A title can be the old
  one of one page and the new one of another, so two pages can swap names."
  [text names]
  ;; Longest first, as a title can have the mention of another page in it.
  (let [renames (map-indexed (fn [i [from to]] [from (str "\u0000" i) to])
                             (sort-by (comp - count key) names))]
    (as-> text text
          (reduce (fn [text [from between _]] (rename-one text from between)) text renames)
          (reduce (fn [text [_ between to]] (rename-one text between to)) text renames))))


(defn unlink
  "Returns the text with the links and tags to a page replaced by its title, and a link that
  shows a name by that name."
  [text title]
  (-> text
      (string/replace named-link (fn [[link name to]] (if (= title to) name link)))
      (text/replace-text (str "#" (page-link title)) title)
      (text/replace-text (page-link title) title)
      (replace-tags #(if (= title %) title (str "#" %)))))


(defn replace-block-refs
  "Returns the text with each reference to a block replaced by what `f` gives for its uid.

  `f` must return a text. Give `(block-ref uid)` to keep a reference. A uid has no
  parentheses in it. References in code are replaced too."
  [text f]
  (string/replace text #"\(\(([^()]+)\)\)" (fn [[_ uid]] (f uid))))
