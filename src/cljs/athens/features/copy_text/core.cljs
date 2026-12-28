(ns athens.features.copy-text.core
  "Blocks written as text to copy.

  Each block is a line with its text, and the blocks inside it follow, in the
  order of the outline. Each level has four more spaces before it. A line break
  inside a text stays as it is, with no spaces after it. Each block ends with a
  line break. The properties of a block are not part of the text.

  A reference `((uid))` to a block shows the text of that block, inside the same
  double parentheses:

  - A reference to no block or page, or to one that is not in the browser, stays as
    it is. A reference to a page
    becomes `(())`.
  - Do not rely on how a reference inside the text that is shown is written.

  A caller names each block by its `:block/uid`. A function throws when no block
  has that uid. A page is not a block."
  (:require
    [athens.features.graph.core :as graph]
    [athens.lib.links.core      :as links]
    [clojure.string             :as string]))


(defn- without-page-brackets
  "The text without `[[` and `]]` around page names. A link with a name of its own,
  `[name]([[page]])` or `[name](((uid)))`, becomes the name."
  [s]
  ;; https://github.com/ryanguill/roam-tools/blob/eda72040622555b52e40f7a28a14744bce0496e5/src/index.js#L336-L345
  (-> s
      (string/replace #"\[([^\[\]]+)\]\((\[\[|\(\()([^\[\]]+)(\]\]|\)\))\)" "$1")
      (string/replace #"\[\[([^\[\]]+)\]\]" "$1")))


(defn- with-referenced-texts
  "The text with the text of each referenced block in place of its uid."
  [s]
  (links/replace-block-refs s (fn [uid]
                                (links/block-ref (if-let [referenced (graph/heading uid)]
                                                   (:block/string referenced)
                                                   uid)))))


(defn- lines
  "The lines of a block and of all that is inside it. `line` gives what follows the
  indentation, from the text of a block."
  [line depth {:block/keys [string children]}]
  (apply str
         (string/join (repeat depth "    "))
         (line string)
         "\n"
         (map #(lines line (inc depth) %) children)))


(defn- list-item
  [s]
  (str "- " (with-referenced-texts s)))


(defn- bare
  [s]
  (-> s without-page-brackets with-referenced-texts))


(defn markdown
  "Returns the blocks and all that is inside them as a Markdown list, in the order
  of `uids`. Returns an empty string when `uids` is empty."
  [uids]
  (string/join (map #(lines list-item 0 (graph/subtree %)) uids)))


(defn plain
  "Returns the blocks and all that is inside them as `markdown` does, without the
  dashes and without the brackets of page links:

  - `[[page]]` becomes `page`. Of page links inside one another, only the inner
    brackets go.
  - `[name]([[page]])` and `[name](((uid)))` become `name`. A named link stays
    when the name of its page has brackets.
  - A text that a reference shows keeps its brackets."
  [uids]
  (string/join (map #(lines bare 0 (graph/subtree %)) uids)))


(defn plain-block
  "Returns one block as `plain` does, without what is inside it."
  [uid]
  (str (bare (:block/string (graph/heading uid))) "\n"))
