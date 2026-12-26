(ns athens.views.comments.rail
  "The margin rail - conversations parked beside the block they are
  about, instead of expanding inside the document.

  A thread used to render inline, under its block, so opening one shoved
  the prose apart. That is what the redesign turns on (see
  designs/comments/README.md): reading and discussing are different modes
  and should not fight over the same column. Here the document never
  reflows - cards are absolutely positioned in a reserved gutter and
  aligned to their anchor by measurement (CommentsRail.tsx).

  This namespace owns only the container and the decision of whether the
  rail is in use. The conversations themselves are rendered by their own
  blocks and portalled in - see CommentsRail.tsx's own docstring for why
  the rail must not enumerate threads itself.

  Narrow viewports have no room for a gutter and keep the inline
  presentation: the same object at a different density, per the design
  language's principle 4, not a second implementation."
  (:require
    ["/components/Comments/CommentsRail" :refer [CommentsRailRoot]]
    [athens.screen :as screen]
    [athens.views.comments.core          :as comments.core]
    [re-frame.core                       :as rf]))


;; The rail needs room for a line of text that reads well and a gutter of 320px, so
;; its breakpoint is its own.

(defn- wide-enough?
  []
  (screen/matches? "(min-width: 1100px)"))


(defn active?
  "Is the rail the presentation in use right now?

  Only a page of blocks has room kept for it: the page list and the graph
  have nothing to comment on.

  Reactive - for views. blocks/core.cljs asks this to decide whether to
  render its threads inline or portal them into the rail, so exactly one
  of the two ever shows a given thread."
  []
  (boolean (and (comments.core/enabled?)
                (not (#{:pages :graph} @(rf/subscribe [:current-route/name])))
                @(rf/subscribe [:comment/show-comments?])
                (wide-enough?))))


(defn comments-rail
  "The empty container. Conversations arrive by portal from their blocks."
  []
  (when (active?)
    [:> CommentsRailRoot]))
