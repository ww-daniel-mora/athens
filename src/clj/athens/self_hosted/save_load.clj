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
        (println "save works while Athens runs. load fills an empty ledger, before Athens starts with it.")
        (println summary)
        (System/exit (if help 0 1)))
      (let [{:keys [config]} (component/start (config/new-config))]
        (println (first arguments) (command (:fluree config) file) "events")
        (shutdown-agents)))))
