(ns athens.features.comments.core
  "Comments: conversations about a block.

  A conversation is a thread of comments. A block can have several. A thread and
  a comment are blocks of the graph. The threads of a block are in its property
  `:comment/threads`. A thread has the properties
  `athens/comment-thread/members`, `athens/comment-thread/subscribers` and, once
  someone resolved it, `athens/comment-thread/resolved`. A comment that someone
  changed has `athens/comment/edited`. These names are stored, and the server
  reads them to decide who may change what.

  `chip` and `panel` are views, so use each as `[chip properties]` or
  `[panel uid properties]`. `athens.features.comments.view` has the margin that
  holds the conversations on a wide screen.

  Whether conversations are shown is kept in the browser. It hides nothing from
  others and removes nothing."
  (:require
    ["/components/Comments/CommentChip" :refer [CommentChip]]
    ["/components/Comments/CommentsRail" :refer [CommentsRailPortal RAIL_WIDTH]]
    [athens.features.comments.impl.events :as events]
    [athens.features.comments.impl.panel :as panel]
    [athens.features.comments.impl.threads :as threads]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.screen :as screen]
    [re-frame.core :as rf]))


(defn enabled?
  "Checks whether this Athens has comments.
  A view that calls this updates when the answer changes."
  []
  (:comments @(rf/subscribe [:feature-flags])))


(defn compose!
  "Opens the box for a new conversation about the block `uid`. The box takes the
  cursor. Only one box for a new conversation is open at a time. The box shows
  also while conversations are hidden. Nothing shows when this Athens has no
  comments.

  The box opens after this returns. The graph has the thread once its first
  comment is sent."
  [uid]
  (rf/dispatch [::events/compose uid]))


(defn shown?
  "Checks whether conversations are shown. They are until someone hides them.
  A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::events/shown?]))


(defn toggle!
  "Shows the conversations, or hides them. Hiding also closes an open box. The
  change happens after this returns."
  []
  (rf/dispatch [::events/toggle]))


(defn chip
  "Draws the mark that a block has conversations, from the properties of the block
  as `athens.features.graph.core` gives them. The mark has the number of comments,
  the people who take part, and whether a thread is unresolved. A tap shows the
  conversations. It draws nothing when the block has no thread, or this Athens has
  no comments. It shows also while conversations are hidden."
  [properties]
  (when-let [summary (and (enabled?)
                          (threads/block-comment-summary properties))]
    [:> CommentChip {:count         (:count summary)
                     :participants  (clj->js (:participants summary))
                     :hasUnresolved (:unresolved? summary)
                     :onOpen        #(rf/dispatch [::events/reveal])}]))


(def ^:private room
  "The least width in pixels, without the right sidebar, that has room for the margin."
  1100)


(defn- room?
  "Checks whether the page keeps a readable width beside the margin. The right sidebar
  takes its share of the window first."
  []
  (let [share (if (right-sidebar/open?) (right-sidebar/width) 0)]
    (screen/matches? (str "(min-width: " (js/Math.ceil (/ room (- 1 (/ share 100)))) "px)"))))


(defn rail-width
  "Returns the width in pixels that the margin with conversations needs now. It is
  0 when there is no margin:

  - the window is narrower than 1100px, not counting an open right sidebar
  - conversations are hidden
  - this Athens has no comments
  - the page is the list of all pages or the graph

  A view that calls this updates when the answer changes."
  []
  (if (and (enabled?)
           (not (#{:pages :graph} @(rf/subscribe [:current-route/name])))
           (shown?)
           (room?))
    RAIL_WIDTH
    0))


(defn panel
  "Draws the conversations of the block `uid`, or nothing. `properties` are its
  properties, as `athens.features.graph.core` gives them. The panel has the
  threads, a box to reply in each, and the box that `compose!` opens.

  In the panel a person can:

  - resolve a thread, and open it again
  - stop the notifications of a thread
  - edit and delete their own comments
  - send with Enter or Ctrl+Enter

  A text stays in its box until the block of the panel is here.

  It draws nothing when:

  - this Athens has no comments
  - the block has no thread and no open box
  - conversations are hidden and no box is open for the block

  While there is a margin (see `rail-width`), the panel is drawn there, beside the
  block."
  [uid properties]
  (when (enabled?)
    (let [threads (threads/threads-from-properties properties)]
      (when (or @(rf/subscribe [::events/editor-on? uid])
                (and (shown?) (seq threads)))
        (if (pos? (rail-width))
          [:> CommentsRailPortal {:anchorUid uid}
           [panel/panel uid threads]]
          [panel/panel uid threads])))))
