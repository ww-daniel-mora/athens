(ns ^:no-doc athens.features.comments.view
  "The margin that holds the conversations beside the page, each level with its
  block, so that they do not move the text apart (designs/comments/README.md). The
  blocks draw their own conversations into it, see `CommentsRail.tsx`."
  (:require
    ["/components/Comments/CommentsRail" :refer [CommentsRailRoot]]
    [athens.features.comments.core :as comments]))


(defn rail
  "Draws the empty margin, or nothing. `athens.features.comments.core/panel` puts
  the conversations in it."
  []
  (when (pos? (comments/rail-width))
    [:> CommentsRailRoot]))
