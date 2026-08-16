(ns athens.dev.agentation
  "Development-only mount for the browser-local Agentation review overlay.

  This namespace is a Shadow devtools preload, not part of athens.core's
  application dependency graph. Release builds therefore cannot accidentally
  ship the annotation tool or its dependencies."
  (:require
    ["/components/App/DevAgentation" :refer [DevAgentation]]
    [reagent.dom.client :as r-dom]))


(defonce host
  (let [node (.createElement js/document "div")]
    (set! (.-id node) "athens-agentation-root")
    (.appendChild (.-body js/document) node)
    node))


(defonce root (r-dom/create-root host))


(r-dom/render root [:> DevAgentation])
