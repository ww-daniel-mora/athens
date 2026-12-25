;; Baseline for the current model: whole graph in DataScript (JVM; the browser's CLJS build is slower).
;; Synthetic Athens-shaped datoms; measures bulk load (= what :datascript/db-dump does on the client),
;; EDN size of the dump, backlinks lookup, and a typed-property query.
(require '[datascript.core :as d])
(def schema {:block/uid {:db/unique :db.unique/identity}
             :node/title {:db/unique :db.unique/identity}
             :block/children {:db/cardinality :db.cardinality/many :db/valueType :db.type/ref}
             :block/refs {:db/cardinality :db.cardinality/many :db/valueType :db.type/ref}
             :block/property-of {:db/valueType :db.type/ref}
             :block/key {:db/valueType :db.type/ref}
             :event/uid {:db/unique :db.unique/identity}
             :block/create {:db/valueType :db.type/ref}
             :block/edits {:db/cardinality :db.cardinality/many :db/valueType :db.type/ref}})
(def n (Long/parseLong (first *command-line-args*)))
(def n-pages (max 20 (quot n 25)))
(def rnd (java.util.Random. 7))
(def words ["graph" "block" "page" "link" "note" "idea" "task" "draft" "review" "plan" "latency" "stream" "sync"])
(defn text [] (apply str (interpose " " (repeatedly (+ 3 (.nextInt rnd 12)) #(words (.nextInt rnd (count words)))))))
(defn datoms []
  ;; entity ids: pages 1..n-pages, blocks after, one event entity per block (create) as today
  (let [pb n-pages bb (+ n-pages n)]
    (concat
      (for [i (range n-pages)] (d/datom (inc i) :node/title (str "Page " i)))
      (mapcat (fn [i]
                (let [e (+ pb i 1) ev (+ bb i 1) page (inc (mod (quot i 25) n-pages))]
                  (cond-> [(d/datom e :block/uid (str "u" i))
                           (d/datom e :block/string (text))
                           (d/datom e :block/open true)
                           (d/datom e :block/order (mod i 25))
                           (d/datom page :block/children e)
                           (d/datom e :block/create ev)
                           (d/datom e :block/edits ev)
                           (d/datom ev :event/uid (str "ev" i))
                           (d/datom ev :event/user "uid-1")]
                    (< (.nextDouble rnd) 0.3) (conj (d/datom e :block/refs (inc (.nextInt rnd n-pages)))))))
              (range n)))))
(def ds (vec (datoms)))
(println "blocks" n "datoms" (count ds))
(defmacro ms [& body] `(let [t# (System/nanoTime) r# (do ~@body)] [(/ (- (System/nanoTime) t#) 1e6) r#]))
(let [[t s] (ms (pr-str (mapv (fn [dt] [(:e dt) (:a dt) (:v dt)]) ds)))]
  (println "dump EDN bytes" (count s) "serialize ms" (long t)))
(let [[t db] (ms (d/init-db ds schema))]
  (println "init-db (sorted bulk load, best case) ms" (long t))
  (let [[t2 db2] (ms (d/db-with (d/empty-db schema) (mapv (fn [dt] [:db/add (:e dt) (:a dt) (:v dt)]) ds)))]
    (println "db-with tx-entries (what :db-dump-handler does) ms" (long t2)))
  (dotimes [_ 3] (d/q '[:find ?b :in $ ?p :where [?b :block/refs ?p]] db 8))
  (let [[t r] (ms (d/q '[:find ?b ?s :in $ ?p :where [?b :block/refs ?p] [?b :block/string ?s]] db 8))]
    (println "backlinks query ms" t "rows" (count r)))
  (let [[t r] (ms (count (d/datoms db :avet :block/refs 8)))]
    (println "backlinks via index ms" t "rows" r))
  (let [[t r] (ms (count (filter #(clojure.string/includes? (:v %) "latency stream sync") (d/datoms db :aevt :block/string))))]
    (println "substring scan over all block strings ms" (long t) "hits" r)))
(let [rt (Runtime/getRuntime)] (System/gc) (println "heap used MB after GC" (quot (- (.totalMemory rt) (.freeMemory rt)) 1048576)))
