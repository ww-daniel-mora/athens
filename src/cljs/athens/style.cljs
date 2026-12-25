(ns athens.style
  (:require
    [athens.config :as config]
    [athens.util :as util]))


(defn init
  []
  ;; hide re-frame-10x by default
  (when config/debug?
    (util/hide-10x)))
