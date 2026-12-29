(ns athens.self-hosted.save-load
  "Copies a graph's op log to a text file and back.

  The file is EDN: a vector of [id event], oldest first."
  (:gen-class)
  (:require
    [athens.self-hosted.components.config :as config]
    [athens.self-hosted.op-log            :as op-log]
    [athens.self-hosted.replay            :as replay]
    [clojure.edn                          :as edn]
    [clojure.java.io                      :as io]
    [clojure.string                       :as string]
    [clojure.tools.cli                    :as cli]
    [com.stuartsierra.component           :as component])
  (:import
    (java.io
      File)
    (java.nio.file
      CopyOption
      Files
      StandardCopyOption)
    (java.util
      UUID)))


(defn- write-events!
  "Returns the number of events."
  [file log]
  (with-open [out (io/writer file)]
    (binding [*out* out, *print-length* nil, *print-level* nil]
      (println "[")
      (let [total (reduce (fn [n {:keys [id event]}]
                            (prn [id event])
                            (inc n))
                          0
                          (op-log/entries log 0))]
        (println "]")
        total))))


(defn save!
  "Writes every event to file, which is replaced only by a complete one. Returns the
  number of events."
  [{:keys [ledger] :as fluree} file]
  (let [log     (or (op-log/open fluree)
                    (throw (ex-info (str "There is no graph in the ledger " ledger) {})))
        target  (.getAbsoluteFile (io/file file))
        _       (when (.isDirectory target)
                  (throw (ex-info (str file " is a folder") {})))
        partial (File/createTempFile "athens" ".partial" (.getParentFile target))]
    (try
      (let [total (write-events! partial log)]
        (Files/move (.toPath partial) (.toPath target)
                    (into-array CopyOption [StandardCopyOption/REPLACE_EXISTING]))
        total)
      (finally
        (.delete partial)))))


(defn- fill!
  "Adds the pairs to an empty log. Throws when what Fluree then has is not what
  the pairs are, or not the graph that they make."
  [log pairs]
  (let [db          (replay/load! log pairs)
        differences (replay/differences log db)]
    (when-not (= pairs (into [] (map (juxt :id :event)) (op-log/entries log 0)))
      (throw (ex-info "The events in Fluree are not those in the file" {})))
    (when-not (every? zero? (vals differences))
      (throw (ex-info "The graph in Fluree is not the one that the events make" differences)))))


(defn- say-refused
  "What someone has to know who brings a file with these events. No text of the graph."
  [refused total]
  (let [{:keys [number id type reason]} (first refused)]
    (str (count refused) " of the " total " events do not fit the events before them, so nothing was written.\n"
         "The first is number " number ", " id ": " (symbol type) " (" (name reason) ").\n"
         "By type: " (string/join ", " (for [[type n] (sort-by (comp - val) (frequencies (map :type refused)))]
                                         (str n " " (symbol type))))
         ".\nWhen there are many, the file may have the newest event first. It needs the oldest first.\n"
         "To load the file as it is, add --accept-misfits. Those events stay in the history, and what they were to do can be missing in the graph.")))


(defn load!
  "Makes the graph's log from file, in place of an import that was not finished.
  Leaves out events that are not of the graph, and says how many. Returns the number
  of events in the file. Never adds to a log that is there.

  Throws, having written nothing, when the server would not have accepted some of the
  events (see `replay/refused`), unless `:accept-misfits?`."
  [fluree file & {:keys [accept-misfits?]}]
  (let [events (edn/read-string (slurp file))
        pairs  (into []
                     (comp (filter (comp replay/of-the-graph? second))
                           ;; Files from older versions have the id as a string.
                           (map (fn [[id event]] [(UUID/fromString (str id)) event])))
                     events)
        refused (when-not accept-misfits? (replay/refused pairs))]
    (when (seq refused)
      (throw (ex-info (say-refused refused (count pairs)) {:type :load/misfits :refused refused})))
    (op-log/drop-unfinished! fluree)
    (op-log/create! fluree #(fill! % pairs))
    (println "Left out" (- (count events) (count pairs)) "events about accounts")
    (count events)))


(def ^:private options
  [["-f" "--file FILE" "The text file to write or read"]
   ["-l" "--ledger LEDGER" "The ledger of another graph than the first, as it is in the graphs table of the account store"]
   [nil "--accept-misfits" "Load also a file with events that do not fit the events before them"]
   ["-h" "--help"]])


(defn -main
  "Works on the ledger of the first graph, or on another one, with the server's
  configuration."
  [& args]
  (let [{:keys [summary errors arguments] {:keys [file ledger help accept-misfits]} :options} (cli/parse-opts args options)
        command ({"save" save! "load" #(load! %1 %2 :accept-misfits? accept-misfits)} (first arguments))]
    (if (or help errors (nil? command) (nil? file))
      (do
        (run! println errors)
        (println "Usage: athens-cli save|load --file FILE [--ledger LEDGER]")
        (println "save works while Athens runs. load makes a new ledger, before Athens starts with it.")
        (println summary)
        (System/exit (if help 0 1)))
      (let [{:keys [config]} (component/start (config/new-config))]
        (try
          (println (first arguments) (command (cond-> (:fluree config) ledger (assoc :ledger ledger)) file) "events")
          (shutdown-agents)
          (catch Exception ex
            (binding [*out* *err*]
              (run! #(println (or (ex-message %) (class %))) (take-while some? (iterate ex-cause ex))))
            (System/exit 1)))))))
