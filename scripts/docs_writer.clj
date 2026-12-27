(ns docs-writer
  "Writes the pages of `clojure -X:docs`."
  (:require
    [codox.writer.html :as html]))


(defn- each-name-once
  [namespace]
  (update namespace :publics #(vals (into (sorted-map) (map (juxt (comp str :name) identity)) %))))


(defn write-docs
  "Writes them as Codox does, with each name once. Codox reads a `.cljc` file with
  macros as ClojureScript and as Clojure, and finds its macros both times."
  [project]
  (html/write-docs (update project :namespaces #(map each-name-once %))))
