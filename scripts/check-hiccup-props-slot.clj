;; Fails when a conditional child that can be nil stands where Reagent looks for
;; an element's props, and more children follow it.
;;
;;   [:<> (when open? [:span]) [:input]]
;;
;; Reagent takes a nil there for "no props", so the children after it move up one
;; place when the condition changes, and React mounts them again: focus, typed
;; text and component state are lost. Give the element a props map first:
;;
;;   [:<> {} (when open? [:span]) [:input]]
;;
;; The forms are read, not analysed: a function call that returns nil is not seen.
;;
;; Usage: clojure -M scripts/check-hiccup-props-slot.clj [dir-or-file ...]
;; Exit 0 when there are none, 1 otherwise.

(require '[clojure.java.io :as io]
         '[clojure.string :as str])


(defn- branches
  "What `form` can evaluate to, as far as its conditionals tell: the forms in the
  tail of each branch. A missing branch is nil."
  [form]
  (if-not (seq? form)
    [form]
    (let [[head & args] form
          each          (fn [forms] (mapcat branches forms))]
      (case (when (symbol? head) (name head))
        ("when" "when-not" "when-let" "when-some" "when-first") (cons nil (branches (last args)))
        ("if" "if-not" "if-let" "if-some") (each [(second args) (nth args 2 nil)])
        "cond" (let [clauses (partition 2 args)]
                 (cond->> (each (map second clauses))
                   (not-any? #(or (keyword? %) (true? %)) (map first clauses)) (cons nil)))
        ;; case and condp throw when nothing matches, so they add no nil.
        "case" (let [clauses (rest args)]
                 (each (concat (take-nth 2 (rest clauses))
                               (when (odd? (count clauses)) [(last clauses)]))))
        "condp" (let [clauses (drop 2 args)]
                  (each (concat (take-nth 2 (rest clauses))
                                (when (odd? (count clauses)) [(last clauses)]))))
        ("and" "some->" "some->>") [nil form]
        "or" (branches (last args))
        ("do" "let" "binding") (branches (last args))
        [form]))))


(defn- child?
  "Whether `form` is certainly a child and not a props map."
  [form]
  (or (string? form)
      (and (vector? form)
           (let [tag (first form)]
             (or (symbol? tag) (and (keyword? tag) (nil? (namespace tag))))))
      (and (seq? form) (= 'for (first form)))))


(defn- conditional-in-props-slot
  "The form in the props slot of the hiccup vector `v`, when it breaks the rule."
  [v]
  (let [tag  (first v)
        slot (cond
               (#{:> :r>} tag) 2
               (= :f> tag) nil
               (and (keyword? tag) (nil? (namespace tag))) 1)]
    (when (and slot (< (inc slot) (count v)))
      (let [form    (nth v slot)
            results (branches form)]
        (when (and (seq? form)
                   (some nil? results)
                   ;; A fragment takes no props but a key, so anything but a map
                   ;; is a child there. Elsewhere `(when x {...})` is props.
                   (if (= :<> tag)
                     (not-every? #(or (nil? %) (map? %)) results)
                     (some child? results)))
          form)))))


(def resolver
  (reify clojure.lang.LispReader$Resolver
    (currentNS [_] 'user)

    (resolveClass [_ sym] sym)

    (resolveAlias [_ sym] sym)

    (resolveVar [_ sym] sym)))


(defn- read-forms
  [file]
  (with-open [reader (clojure.lang.LineNumberingPushbackReader. (io/reader file))]
    (binding [*read-eval*              false
              *reader-resolver*        resolver
              *default-data-reader-fn* (fn [_tag value] value)]
      (doall (take-while #(not= ::end %)
                         (repeatedly #(read {:read-cond :allow :features #{:cljs} :eof ::end} reader)))))))


(def files
  (for [root (or (seq *command-line-args*) ["src/cljs" "src/cljc"])
        file (file-seq (io/file root))
        :when (re-find #"\.clj[sc]$" (str file))]
    file))


(when (empty? files)
  (println "FAIL: no source files found")
  (System/exit 1))


(def problems
  (for [file  (sort files)
        top   (read-forms file)
        v     (tree-seq coll? seq top)
        :when (vector? v)
        :let  [form (conditional-in-props-slot v)]
        :when form]
    (str file ":" (:line (meta form)) ": " (first form) " in the props slot of "
         (str/join " " (take (if (#{:> :r>} (first v)) 2 1) v))
         " can be nil; put a props map before it")))


(run! println problems)
(System/exit (if (seq problems) 1 0))
