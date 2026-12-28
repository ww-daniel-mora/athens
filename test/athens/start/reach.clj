(ns athens.start.reach
  "Which namespaces the app loads, read from the source files when the test compiles."
  (:require
    [clojure.java.io :as io]
    [clojure.tools.reader :as reader]
    [clojure.tools.reader.reader-types :as reader-types]))


(defn- ns-form
  [file]
  (binding [reader/*data-readers* {}]
    (reader/read {:read-cond :allow :features #{:cljs} :eof nil}
                 (reader-types/indexing-push-back-reader (slurp file)))))


(defn- requires
  [form]
  (for [clause form
        :when (and (seq? clause) (= :require (first clause)))
        spec  (rest clause)
        :let  [spec (if (vector? spec) spec [spec])]
        ;; An `:as-alias` loads nothing.
        :when (and (symbol? (first spec))
                   (not (some #{:as-alias} spec)))]
    (first spec)))


(defn- sources
  []
  (for [root ["src/cljs" "src/cljc"]
        file (file-seq (io/file root))
        :when (re-find #"\.clj[sc]$" (.getName file))
        :let  [form (ns-form file)]
        :when (seq? form)]
    {:ns   (second form)
     :file file
     :deps (requires form)}))


(defmacro unreached
  "`:unreached`: the namespaces that register something when they load, an entry of the
  \"/\" menu, an entry of the menu of a block, a way to draw blocks, or an event, effect or subscription of re-frame, and
  that the app, which starts at `start`, never loads. `:adding`: all that add to a
  menu or draw blocks, so that a test sees that there is one."
  [start]
  (let [start    (second start)
        all      (sources)
        deps     (into {} (map (juxt :ns :deps)) all)
        reached  (loop [seen #{} todo [start]]
                   (if-let [n (first todo)]
                     (if (seen n)
                       (recur seen (rest todo))
                       (recur (conj seen n) (concat (rest todo) (deps n))))
                     seen))
        matching (fn [pattern]
                   (sort-by str (for [{:keys [ns file]} all
                                      :when (re-find pattern (slurp file))]
                                  ns)))
        adding   (matching #"\((editor/add-command!|block-types/register!|outline/add-menu-items!)")
        events   (matching #"\((rf/)?reg-(event-db|event-fx|sub|fx|cofx)\s")]
    {:adding    (mapv str adding)
     :unreached (vec (for [n (distinct (concat adding events))
                           :when (not (reached n))]
                       (str n)))}))
