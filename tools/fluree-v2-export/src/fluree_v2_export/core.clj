(ns fluree-v2-export.core
  "Writes the event log of an Athens that kept it in Fluree 2 to a file that
  `scripts/athens-cli.sh load` reads. See README.md."
  (:require
    [clojure.data.json      :as json]
    [clojure.edn            :as edn]
    [clojure.java.io        :as io]
    [clojure.string         :as str]
    [fluree-v2-export.serde :as serde]
    [fluree.db.api          :as fdb])
  (:import
    (java.util
      UUID)))


(def ^:private ledger "events/log")


(defn- entry
  [{id "event/id", data "event/data"}]
  [(UUID/fromString id) (edn/read-string data)])


(defn- checked
  "Fluree answers a failed query with the exception instead of throwing it."
  [answer]
  (if (instance? Throwable answer)
    (throw answer)
    answer))


(defn- events
  "Every event in the ledger, in order."
  [conn]
  (let [db (fdb/db conn ledger)]
    (->> (iteration (fn [page]
                      (let [items (checked @(fdb/query db {:select {"?event" ["*"]}
                                                           :where  [["?event" "event/id" "?id"]
                                                                    ["?event" "event/order" "?order"]]
                                                           :opts   {:orderBy ["ASC" "?order"]
                                                                    :limit   100
                                                                    :offset  (* 100 page)}}))]
                        {:items (seq items) :next-page (inc page)}))
                    :somef :items, :vf :items, :kf :next-page, :initk 0)
         (sequence cat)
         (map entry))))


(defn- attempted-events
  "Every event that was ever sent to the ledger, also those in transactions that
  failed. For a ledger whose index is damaged."
  [conn]
  (->> (iterate inc 1)
       (map (fn [block]
              @(fdb/block-query conn ledger {:block block :pretty-print true})))
       (take-while #(not (some-> (ex-message %) (str/starts-with? "Start block is out of range"))))
       (mapcat checked)
       (mapcat :asserted)
       (keep #(get % "_tx/tx"))
       (mapcat #(get (json/read-str %) "tx"))
       (filter #(get % "event/data"))
       (map entry)))


(defn- write!
  [file entries]
  (with-open [out (io/writer file)]
    (binding [*out* out, *print-length* nil, *print-level* nil]
      (println "[")
      (let [total (reduce (fn [n entry] (prn entry) (inc n)) 0 entries)]
        (println "]")
        total))))


(defn -main
  [address file & [mode]]
  (let [conn  (fdb/connect address {:serializer (serde/json-serde)})
        total (write! file (if (= "attempted" mode) (attempted-events conn) (events conn)))]
    (println "Wrote" total "events to" file)
    (fdb/close conn)
    (System/exit 0)))
