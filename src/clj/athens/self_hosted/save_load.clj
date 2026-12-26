(ns athens.self-hosted.save-load
  "Copies a graph's op log to a text file and back.

  The file is EDN: a vector of [id event], oldest first."
  (:gen-class)
  (:require
    [athens.self-hosted.components.config :as config]
    [athens.self-hosted.history           :as history]
    [athens.self-hosted.op-log            :as op-log]
    [clojure.edn                          :as edn]
    [clojure.java.io                      :as io]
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
  [{:keys [url ledger] :as fluree} file]
  (let [log     (or (op-log/open fluree)
                    (throw (ex-info (str "There is no graph in the ledger " ledger " at " url) {})))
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
  (let [db          (history/load! log pairs)
        differences (history/differences log db)]
    (when-not (= pairs (into [] (map (juxt :id :event)) (op-log/entries log 0)))
      (throw (ex-info "The events in Fluree are not those in the file" {})))
    (when-not (every? zero? (vals differences))
      (throw (ex-info "The graph in Fluree is not the one that the events make" differences)))))


(defn load!
  "Makes the graph's log from file, in place of an import that was not finished.
  Leaves out events that are not of the graph, and says how many. Returns the number
  of events in the file. Never adds to a log that is there."
  [fluree file]
  (let [events (edn/read-string (slurp file))
        pairs  (into []
                     (comp (filter (comp history/of-the-graph? second))
                           ;; Files from older versions have the id as a string.
                           (map (fn [[id event]] [(UUID/fromString (str id)) event])))
                     events)]
    (op-log/drop-unfinished! fluree)
    (op-log/create! fluree #(fill! % pairs))
    (println "Left out" (- (count events) (count pairs)) "events about accounts")
    (count events)))


(def ^:private options
  [["-f" "--file FILE" "The text file to write or read"]
   ["-h" "--help"]])


(defn -main
  "Works on the ledger that the server uses, with the server's configuration."
  [& args]
  (let [{:keys [summary errors arguments] {:keys [file help]} :options} (cli/parse-opts args options)
        command ({"save" save! "load" load!} (first arguments))]
    (if (or help errors (nil? command) (nil? file))
      (do
        (run! println errors)
        (println "Usage: athens-cli save|load --file FILE")
        (println "save works while Athens runs. load makes a new ledger, before Athens starts with it.")
        (println summary)
        (System/exit (if help 0 1)))
      (let [{:keys [config]} (component/start (config/new-config))]
        (try
          (println (first arguments) (command (:fluree config) file) "events")
          (shutdown-agents)
          (catch Exception ex
            (binding [*out* *err*]
              (run! #(println (or (ex-message %) (class %))) (take-while some? (iterate ex-cause ex))))
            (System/exit 1)))))))
