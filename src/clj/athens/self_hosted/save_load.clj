(ns athens.self-hosted.save-load
  "Copies a graph's op log to a text file and back.

  The file is EDN: a vector of [id event], oldest first."
  (:gen-class)
  (:require
    [athens.self-hosted.op-log :as op-log]
    [clojure.edn               :as edn]
    [clojure.java.io           :as io]
    [clojure.tools.cli         :as cli])
  (:import
    (java.util
      UUID)))


(defn save!
  "Returns the number of events written."
  [log-path file]
  (when-not (.exists (io/file log-path))
    (throw (ex-info (str "There is no log at " log-path) {})))
  (let [log (op-log/open! log-path)]
    (try
      (with-open [out (io/writer file)]
        (binding [*out* out, *print-length* nil, *print-level* nil]
          (println "[")
          (let [total (reduce (fn [n {:keys [id event]}]
                                (prn [id event])
                                (inc n))
                              0
                              (op-log/entries log 0))]
            (println "]")
            total)))
      (finally
        (op-log/close! log)))))


(defn load!
  "Creates a log from file. Never adds to one that exists. Returns the number of
  events read."
  [log-path file]
  (when (.exists (io/file log-path))
    (throw (ex-info (str "There is already a log at " log-path ". Move it away first.") {})))
  (let [entries (edn/read-string (slurp file))
        log     (op-log/open! log-path)]
    (try
      ;; Files from older versions have the id as a string.
      (op-log/append-all! log (map (fn [[id event]] [(UUID/fromString (str id)) event]) entries))
      (count entries)
      (finally
        (op-log/close! log)))))


(def ^:private options
  [["-l" "--log PATH" "The op log, a SQLite file"
    :default "/srv/athens/datascript/op-log.sqlite"]
   ["-f" "--file FILE" "The text file to write or read"]
   ["-h" "--help"]])


(defn -main
  [& args]
  (let [{:keys [summary errors arguments] {:keys [log file help]} :options} (cli/parse-opts args options)
        command ({"save" save! "load" load!} (first arguments))]
    (if (or help errors (nil? command) (nil? file))
      (do
        (run! println errors)
        (println "Usage: athens-cli save|load --file FILE [--log PATH]")
        (println "Stop Athens before using load. save works while it runs.")
        (println summary)
        (System/exit (if help 0 1)))
      (println (first arguments) (command log file) "events"))))
