(ns athens.features.page-finder.core
  "Finds the pages that someone means in a text without a link to them, such as a
  dictated one."
  (:require
    [athens.common-db        :as common-db]
    [athens.lib.dates.core   :as dates]
    [athens.lib.links.core   :as links]
    [clojure.string          :as string]
    [datascript.core         :as d]))


(def ^:private closest-enough
  "Measured with bekko-embedding-v1-a25m and 42 sentences. Below it most are wrong."
  0.4)


(def ^:private most-guesses 5)
(def ^:private most-words 6)


(def ^:private little-words
  "What no name in other words starts or ends with. A language without a list here gets
  more phrases to look at, and nothing else changes."
  (into #{}
        (mapcat #(string/split % #" "))
        ["a an the i we you he she it they my our your his her their its this that these those is are was were be been am"
         "do does did have has had will would should could can may might must to of in on at for from by with without about"
         "as and or but so if when than then because again still too very really not no just what how why whether me us them"
         "there here more both all any some okay maybe up out off over before after"]))


(defn- words
  "The words of a text, each with its place and without the difference between forms
  such as `Backup`, `backups` and `backup's`."
  [text]
  (let [matcher (re-matcher #"[\p{L}\p{M}\p{N}]+(?:['’-][\p{L}\p{M}\p{N}]+)*" text)]
    (loop [found []]
      (if (.find matcher)
        (let [word (string/lower-case (.group matcher))]
          (recur (conj found {:start (.start matcher)
                              :end   (.end matcher)
                              :word  word
                              :form  (string/replace word #"(?<=[^\s]{3})(?:['’]s|(?<!s)s)$" "")})))
        found))))


(defn- forms
  [text]
  (mapv :form (words text)))


(defn- for-people?
  "Whether a page with this title can be one that people write in: not one that Athens keeps
  for itself, the name of a property, or a day."
  [title]
  (not (or (string/starts-with? title "athens/")
           (string/starts-with? title ":")
           (re-find #"[\[\]#\n]" title)
           (dates/title-to-date title))))


(defn- of-people?
  "Whether people made this page to write in it. A property or a type is none."
  [db e title]
  (not (or (not (for-people? title))
           (seq (d/datoms db :avet :block/key e))
           ;; A type has properties like `:type/properties`.
           (some #(some-> (common-db/property-key db (:e %)) (string/starts-with? ":type/"))
                 (d/datoms db :avet :block/property-of e)))))


(defn- titles
  [db]
  (into [] (keep (fn [{e :e title :v}] (when (of-people? db e title) title))) (d/datoms db :aevt :node/title)))


(defn- by-name
  "A map from the words of each name to the title of its page. A page has its title as a
  name, and each other text that a link to it shows, unless links to two pages show it."
  [db titles]
  (let [there? (set titles)
        shown  (->> (d/datoms db :aevt :block/string)
                    (mapcat (comp links/named-links :v))
                    (filter (comp there? :title))
                    (group-by (comp forms :name)))]
    (-> (into {}
              (keep (fn [[name links]]
                      (let [pages (distinct (map :title links))]
                        (when-not (next pages) [name (first pages)]))))
              shown)
        ;; The first in order wins when two titles differ in form only.
        (into (map (juxt forms identity)) (sort #(compare %2 %1) titles))
        (dissoc []))))


(defn- phrases
  "Runs of up to `longest` words that stand next to each other."
  [words longest]
  (for [i (range (count words))
        n (range 1 (inc (min longest (- (count words) i))))]
    (subvec words i (+ i n))))


(defn- place
  [phrase]
  {:start (:start (first phrase)) :end (:end (peek phrase))})


(defn- apart?
  [a b]
  (or (<= (:end a) (:start b)) (<= (:end b) (:start a))))


(defn- add-fitting
  "`found` and those of `more`, the best first, that are on other words and of other pages."
  [found more]
  (reduce (fn [found mention]
            (cond-> found
              (every? #(and (apart? mention %) (not= (:title mention) (:title %))) found) (conj mention)))
          found
          more))


(defn- named
  "Where the text has a name of a page, the longest first."
  [words names]
  (let [longest (transduce (map count) max 0 (keys names))]
    (->> (phrases words longest)
         (keep (fn [phrase]
                 (when-some [title (names (mapv :form phrase))]
                   (when-not (every? (comp little-words :word) phrase)
                     (assoc (place phrase) :title title :sure? true)))))
         (sort-by (juxt #(- (:start %) (:end %)) :start)))))


(defn- sentences
  [text]
  (let [matcher (re-matcher #"[^.!?\n]+(?:[.!?](?!\s)[^.!?\n]+)*" text)]
    (loop [found []]
      (if (.find matcher)
        (recur (conj found {:start (.start matcher) :end (.end matcher) :text (string/trim (.group matcher))}))
        found))))


(defn- meant
  "Where the text says something close to a title in other words, the closest first. What
  the whole sentence is about counts as much as the phrase: alone, a phrase like \"way
  home\" is close to any page about a home."
  [text words titles alike]
  (let [said    (for [sentence (sentences text)
                      phrase   (phrases (filterv #(not (apart? sentence %)) words) most-words)
                      :when    (not-any? little-words [(:word (first phrase)) (:word (peek phrase))])]
                  (assoc (place phrase) :sentence (:text sentence)))
        text-of #(subs text (:start %) (:end %))
        asked   (vec (distinct (mapcat (juxt text-of :sentence) said)))
        scores  (zipmap asked (when (seq asked) (alike titles asked)))]
    (->> said
         (keep (fn [{:keys [sentence] :as phrase}]
                 (let [[score title] (reduce (fn [[best :as before] [title a b]]
                                               (let [score (/ (+ a b) 2)]
                                                 (if (< best score) [score title] before)))
                                             [-1 nil]
                                             (map vector titles (scores (text-of phrase)) (scores sentence)))]
                   (when (<= closest-enough score)
                     (assoc (select-keys phrase [:start :end]) :title title :sure? false :score score)))))
         (sort-by (juxt (comp - :score) :start)))))


(defn pages-in
  "Finds the pages that `text` mentions. Returns a map for each mention, in the order of
  the text:

  - `:title`: the title of the page.
  - `:start` and `:end`: where the text says it, as for `subs`.
  - `:sure?`: whether the text has a name of the page: its title, or a text that a link in
    the graph shows for it. Capital letters and an s at the end make no difference.
    Otherwise the text says something close to the title in other words.

  No two mentions overlap, and each page comes once. At most five are not sure. Days,
  types, properties and the pages that Athens keeps for itself are never found.

  `alike` tells how close texts are to titles, like
  `athens.features.meaning.core/alike` without its first argument. Without it, all
  mentions are sure."
  [db text alike]
  (let [titles (titles db)
        words  (words text)
        sure   (add-fitting [] (named words (by-name db titles)))
        others (when (and alike (seq titles))
                 (drop (count sure) (add-fitting sure (meant text words titles alike))))]
    (->> (concat sure (take most-guesses others))
         (map #(dissoc % :score))
         (sort-by :start)
         vec)))


(defn- as-title
  "`name` with a capital letter at the start, unless its first word has its own way, like
  `iPhone`."
  [name]
  (if (re-find #"^[^\s\p{Lu}]*(?:\s|$)" name)
    (str (string/upper-case (subs name 0 1)) (subs name 1))
    name))


(defn new-pages-in
  "Finds which of `names` could become a page, for a program that found them in `text`.
  Returns a map for each, in the order of the text:

  - `:title`: the name as the text has it, with a capital letter at the start.
  - `:start` and `:end`: where the text says it first, as for `subs`.

  Leaves out a name that the text does not have as entire words, and one that a page has
  already, as its title or in a link. The same goes for a day and for a title that Athens
  keeps for itself. When two names overlap, the one that comes first in `names` stays.
  There are five at most."
  [db text names]
  (let [spoken (words text)
        known  (by-name db (mapv :v (d/datoms db :aevt :node/title)))]
    (->> names
         (keep (fn [name]
                 (let [name   (string/trim name)
                       wanted (mapv :word (words name))]
                   (when (and (seq wanted) (for-people? name) (not (known (forms name))))
                     (when-some [phrase (first (filter #(= wanted (mapv :word %))
                                                       (partition (count wanted) 1 spoken)))]
                       (let [{:keys [start end] :as place} (place (vec phrase))]
                         (assoc place :title (as-title (subs text start end)))))))))
         (add-fitting [])
         (take most-guesses)
         (sort-by :start)
         vec)))
