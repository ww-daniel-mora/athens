(ns athens.self-hosted.web.graph-address
  "Which graph an address is of. The first graph is at `/`, where it was before there
  could be others. Any other is at `/g/{uid}/`, and has everything there that the first
  one has at `/`: the client, `/ws` and `/api/v1`. The client reads addresses in
  `athens.graph-address`."
  (:require
    [athens.features.graph-access.core :as graph-access]))


(defn address
  "Where a browser opens the graph."
  [graph]
  (if (= graph-access/first-graph graph)
    "/"
    (str "/g/" graph "/")))


(defn parse
  "`{:graph uid :uri uri}` for an address in `/g/`, where `uri` is what it would be in the
  first graph. Nil for any other address, and for the first graph, which is not there."
  [uri]
  (when-some [[_ graph path] (re-matches #"/g/([a-z0-9]+)(/.*)?" uri)]
    (when-not (= graph-access/first-graph graph)
      {:graph graph :uri (or path "/")})))
