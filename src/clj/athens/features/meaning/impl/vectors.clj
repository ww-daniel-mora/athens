(ns ^:no-doc athens.features.meaning.impl.vectors
  "The vectors of the blocks: numbers that a service made of their texts. They are in a
  ledger of their own beside that of the graph, which can be deleted at any time.

  Each vector is kept with a mark, which tells whether it is still that of the text."
  (:require
    [athens.self-hosted.fluree :as fluree]
    [clojure.string            :as string])
  (:import
    (java.net
      URLDecoder
      URLEncoder)
    (java.nio.charset
      StandardCharsets)))


(def ^:private block-prefix "urn:athens:block/uid/")


(defn- iri
  [uid]
  (str "<" block-prefix (URLEncoder/encode ^String uid StandardCharsets/UTF_8) ">"))


(defn- uid-of
  [iri]
  (URLDecoder/decode (subs (str iri) (count block-prefix)) StandardCharsets/UTF_8))


(defn- literal
  [numbers]
  (str "\"[" (string/join "," numbers) "]\"^^<https://ns.flur.ee/db#embeddingVector>"))


(defn- made-with
  [connection]
  (when (fluree/ledger? connection)
    (:with (first (fluree/select connection "SELECT ?with { <urn:athens-meaning:vectors> <urn:athens-meaning:with> ?with }")))))


(defn- empty-ledger?
  [connection]
  (empty? (fluree/select connection "SELECT ?s { { ?s ?p ?o } UNION { GRAPH ?g { ?s ?p ?o } } } LIMIT 1")))


(defn open!
  "The ledger of `config` (see `fluree/connect`), with the vectors that were made in the
  way that the text `with` tells. Vectors that were made in another way cannot be
  compared with new ones, so then it starts empty.

  Refuses a ledger that holds anything else, such as a graph: it would be deleted."
  [config with]
  (let [connection (fluree/connect config)
        before     (made-with connection)]
    (when-not (= with before)
      (when (fluree/ledger? connection)
        (when-not (or before (empty-ledger? connection))
          (throw (ex-info "The ledger for the search by meaning holds something else" {:type :meaning/other-ledger})))
        (fluree/drop-ledger! connection))
      (fluree/create-ledger! connection)
      (fluree/update! connection (str "INSERT DATA { <urn:athens-meaning:vectors> <urn:athens-meaning:with> " (fluree/literal with) " }")))
    connection))


(defn marks
  "A map from the uid of each block that has a vector to its mark."
  [connection]
  (into {}
        (map (fn [{:keys [block mark]}] [(uid-of block) mark]))
        (fluree/select connection "SELECT ?block ?mark { ?block <urn:athens-meaning:mark> ?mark }")))


(defn replace!
  "Removes the vectors of the blocks `uids`, and adds `new`, of which each has a `:uid`, a
  `:mark` and a `:vector`. All of it, or nothing."
  [connection uids new]
  (fluree/update! connection
                  (str "DELETE { ?block ?p ?o } WHERE { VALUES ?block { " (string/join " " (map iri uids)) " } ?block ?p ?o }"
                       (when (seq new)
                         (str " ;\nINSERT DATA { "
                              (string/join " .\n" (for [{:keys [uid mark vector]} new]
                                                    (str (iri uid) " <urn:athens-meaning:mark> " (fluree/literal mark)
                                                         " ; <urn:athens-meaning:vector> " (literal vector))))
                              " }")))))


(defn nearest
  "Up to `n` blocks whose vectors are the closest to `numbers`, as [uid score], the
  closest first. A score is at most 1, and here at least `min-score`."
  [connection numbers min-score n]
  ;; This form is the one that Fluree answers without its general, slower way.
  (mapv (fn [{:keys [block score]}] [(uid-of block) (min 1.0 (parse-double score))])
        (fluree/select connection
                       (str "SELECT ?block ?score { VALUES ?asked { " (literal numbers) " }
                                                    ?block <urn:athens-meaning:vector> ?vector .
                                                    BIND(dotProduct(?vector, ?asked) AS ?score)
                                                    FILTER(?score >= " (double min-score) ") }
                             ORDER BY DESC(?score) LIMIT " n))))
