(ns athens.self-hosted.save-load
  "Copies a graph's op log to a text file and back.

  The file is EDN: a vector of [id event], oldest first."
  (:gen-class)
  (:require
    [athens.self-hosted.history :as history]
    [athens.self-hosted.op-log  :as op-log]
    [clojure.edn                :as edn]
    [clojure.java.io            :as io]
    [clojure.tools.cli          :as cli])
  (:import
    (java.util
      UUID)))


(defn save!
  "Returns the number of events written."
  [fluree file]
  (let [log (op-log/open! fluree)]
    (with-open [out (io/writer file)]
      (binding [*out* out, *print-length* nil, *print-level* nil]
        (println "[")
        (let [total (reduce (fn [n {:keys [id event]}]
                              (prn [id event])
                              (inc n))
                            0
                            (op-log/entries log 0))]
          (println "]")
          total)))))


(defn load!
  "Fills an empty log from file, and compares what Fluree then has with the file
  and with the graph that the events make. Returns the number of events, or
  throws. Never adds to a log that has events."
  [fluree file]
  (let [;; Files from older versions have the id as a string.
        pairs       (mapv (fn [[id event]] [(UUID/fromString (str id)) event])
                          (edn/read-string (slurp file)))
        log         (op-log/open! fluree)
        db          (history/load! log pairs)
        differences (history/differences log db)]
    (when-not (= pairs (into [] (map (juxt :id :event)) (op-log/entries log 0)))
      (throw (ex-info "The events in Fluree are not those in the file" {})))
    (when-not (every? zero? (vals differences))
      (throw (ex-info "The graph in Fluree is not the one that the events make" differences)))
    (count pairs)))


(def ^:private options
  [["-u" "--url URL" "The Fluree server" :default "http://fluree:8090"]
   ["-l" "--ledger NAME" "The ledger of the graph" :default "athens"]
   ["-f" "--file FILE" "The text file to write or read"]
   ["-h" "--help"]])


(defn -main
  [& args]
  (let [{:keys [summary errors arguments] {:keys [url ledger file help]} :options} (cli/parse-opts args options)
        command ({"save" save! "load" load!} (first arguments))]
    (if (or help errors (nil? command) (nil? file))
      (do
        (run! println errors)
        (println "Usage: athens-cli save|load --file FILE [--url URL] [--ledger NAME]")
        (println "FLUREE_TOKEN holds the token, if the server asks for one.")
        (println "Stop Athens before using load. save works while it runs.")
        (println summary)
        (System/exit (if help 0 1)))
      (do
        (println (first arguments)
                 (command {:url url :ledger ledger :token (not-empty (System/getenv "FLUREE_TOKEN"))} file)
                 "events")
        (shutdown-agents)))))
