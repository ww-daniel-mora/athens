(ns ^:no-doc athens.features.meaning.impl.texts
  "What is said about each block to the service that finds its meaning. A block alone often
  says little, so its text has the title of its page and the text of the block above it."
  (:require
    [athens.common-db :as common-db]
    [clojure.string   :as string]
    [datascript.core  :as d]))


(def ^:private longest
  "How many characters of a text are used. Services take about 500 words or more."
  {:above 200 :all 2000})


(defn- start-of
  "The first `n` characters of `text`, without half of a character at the end."
  [text n]
  (if (<= (count text) n)
    text
    (subs text 0 (cond-> n (Character/isHighSurrogate (nth text (dec n))) dec))))


(defn- plain
  "The text with the texts of the blocks that it refers to, and without the brackets of
  links."
  [db uid text]
  (-> (if (string/includes? text "((")
        (common-db/text-without db (constantly true) #(or (:block/string %) (:node/title %)) uid)
        text)
      (string/replace #"\[\[|\]\]" "")
      string/trim))


(defn- key-starts-with?
  "Whether the entity `e` is the value of a property whose name starts like this."
  [db prefix e]
  (some-> (common-db/property-key db e) (string/starts-with? prefix)))


(defn- notification?
  "Whether the block tells someone about another one. It repeats the text of that."
  [db e]
  (some #(= "athens/notification/type" (common-db/property-key db (:e %)))
        (d/datoms db :avet :block/property-of e)))


(defn- held
  "What is right under a page or a block. Not what Athens keeps in a property like
  `athens/notification/is-read`: that is for programs, with all that is under it."
  [db e]
  (concat (map :v (d/datoms db :eavt e :block/children))
          (remove #(key-starts-with? db "athens/" %) (map :e (d/datoms db :avet :block/property-of e)))))


(defn- on-page
  "The [uid text] of every block of the page with this entity id that says something."
  [db page title]
  ;; A loop, since a page can be deeper than the stack.
  (loop [left  (into () (map #(vector % nil)) (held db page))
         found []]
    (if-some [[e above] (peek left)]
      (let [uid   (common-db/v-by-ea db e :block/uid)
            text  (common-db/v-by-ea db e :block/string)
            text  (when-not (or (string/blank? text)
                                ;; Such as `:entity/type`. But comments are under `:comment/threads`.
                                (key-starts-with? db ":" e)
                                (notification? db e))
                    (not-empty (plain db uid text)))
            below (start-of (or text "") (:above longest))]
        (recur (into (pop left) (map #(vector % (not-empty below))) (held db e))
               (cond-> found
                 text (conj [uid (start-of (string/join ": " (remove nil? [title above text])) (:all longest))]))))
      found)))


(defn all
  "A map from the uid of each block that says something to its text."
  [db]
  (into {} (mapcat (fn [{page :e title :v}] (on-page db page title))) (d/datoms db :aevt :node/title)))
