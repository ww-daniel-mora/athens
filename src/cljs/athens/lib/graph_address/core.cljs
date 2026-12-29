(ns athens.lib.graph-address.core
  "Which graph an address is of. One server can hold several graphs. The first is at `/`,
  any other at `/g/{uid}/`, and each has its part of the API and its live connection at its
  own address. `athens.self-hosted.web.graph-address` is the same on the server.")


(defn root
  "Returns what to put before a path of the server, such as `/ws`, for the graph that the
  path `pathname` of a page is in: `/g/{uid}`, or an empty text for the first graph. Every
  other path is one of the first graph."
  [pathname]
  (or (re-find #"^/g/[a-z0-9]+(?=/|$)" pathname)
      ""))


(defn current-root
  "Returns the `root` of the page that the browser shows."
  []
  (root (.. js/window -location -pathname)))
