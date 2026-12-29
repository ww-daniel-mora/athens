(ns ^:no-doc athens.features.graphs.impl.device
  "What this device keeps about graphs, and shows of them. It keeps addresses and uids,
  which say nothing about what is written."
  (:require
    ["/components/theme/themeColor" :refer [setThemeColor]]
    [athens.util :as util]))


(def ^:private storage-key "athens/graphs")


(defn- kept
  []
  (or (util/local-storage-get storage-key) {}))


(defn remember!
  "Keeps the address of the graph that is open, and the uid of a page as `[address uid]`,
  where nil is the start of the graph."
  [{address :last [of uid :as page] :page}]
  (util/local-storage-set! storage-key
                           (cond-> (assoc (kept) :last address)
                             page (assoc-in [:pages of] uid))))


(defn last-address
  []
  (:last (kept)))


(defn way-back
  "The address of a graph, at the page that was open there."
  [address]
  (let [uid (get-in (kept) [:pages address])]
    (cond-> address uid (str "#/page/" uid))))


(defn show-color!
  "Puts a color of the theme on the whole page as `--graph-color`. Nil takes it away."
  [color]
  (let [style (.. js/document -documentElement -style)]
    (if color
      (.setProperty style "--graph-color" (str "var(--chakra-colors-graph\\." (name color) ")"))
      (.removeProperty style "--graph-color")))
  ;; The menus of a theme can have it, and the browser's bars have the color of the menus.
  (setThemeColor))
