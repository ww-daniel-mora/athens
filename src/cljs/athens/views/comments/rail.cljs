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
    [athens.views.comments.core          :as comments.core]
    [re-frame.core                       :as rf]))


;; Narrow-viewport detection, mirroring athens.madlibs.stepper's
;; coarse-pointer sub: a matchMedia list read once at load and kept
;; current by its own change listener. The breakpoint is the rail's own
;; (it needs room for a readable prose measure AND a 320px gutter)
;; rather than the app's generic md, but the mechanism is deliberately
;; the one already proven here instead of a second approach.

(def ^:private wide-enough-mql
  (when (exists? js/window)
    (.matchMedia js/window "(min-width: 1100px)")))


(rf/reg-event-db
  :comments.rail/set-wide!
  (fn [db [_ wide?]]
    (assoc db :comments.rail/wide? wide?)))


(rf/reg-sub
  :comments.rail/wide?
  (fn [db _]
    (:comments.rail/wide? db (if wide-enough-mql (.-matches wide-enough-mql) true))))


;; Not ^:private - this defonce exists only for its addEventListener side
;; effect at namespace load and is never read again (same convention, and
;; same clj-kondo reason, as stepper's coarse-pointer-listener).
(defonce wide-listener
  (when wide-enough-mql
    (.addEventListener wide-enough-mql "change"
                       (fn [e] (rf/dispatch [:comments.rail/set-wide! (.-matches e)])))))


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
                @(rf/subscribe [:comments.rail/wide?]))))


(defn comments-rail
  "The empty container. Conversations arrive by portal from their blocks."
  []
  (when (active?)
    [:> CommentsRailRoot]))
