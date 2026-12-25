(ns athens.features.right-sidebar.core
  "The right sidebar: a list of pages, blocks and graphs kept beside the page.

  It is saved with the user, so it is the same on each of their devices, and
  each user has their own.
  This namespace is all that other code may use; `impl` can change at any time.

  What a sidebar shows is written as [:page title], [:graph title] or
  [:block uid]. An item is one entry in the list, and has an :id of its own.
  A command that is given another kind, or an id that is no item's, changes
  nothing. Only open-item! and toggle! open a closed sidebar. Each command is
  one edit of the graph, so one step to undo, and is saved in the event log
  under :right-sidebar/ and its name without the !."
  (:require
    [athens.features.right-sidebar.impl.events :as events]
    [athens.features.right-sidebar.impl.subs :as subs]
    [re-frame.core :as rf]))


;; Questions. Inside a view, the view follows the answer.

(defn open?
  "Whether the sidebar is switched on."
  []
  @(rf/subscribe [::subs/open?]))


(defn items
  "The items from top to bottom, as {:id :shows :expanded?}. One whose page or
  block does not exist is not listed, but is kept: it is listed again when that
  is back, unless a command has taken it out meanwhile. A saved item of a kind
  not known here is not listed either."
  []
  @(rf/subscribe [::subs/items]))


(defn shows?
  "Whether an item shows this."
  [shown]
  (boolean (some #(= shown (:shows %)) (items))))


(defn width
  "The width on a wide screen, as a percentage of the window. 32 until it is
  set, and when the saved value is not a number."
  []
  @(rf/subscribe [::subs/width]))


;; Commands

(defn inside?
  "Whether this DOM element is the sidebar or is in it. False for nil."
  [element]
  (boolean (some-> element (.closest "#right-sidebar"))))


;; Commands

(defn open-item
  "The event that does what open-item! does, for event handlers to return.
  Other code calls open-item!."
  [shown]
  [::events/open-item shown])


(defn open-item!
  "Puts a new expanded item that shows this on top, opens the sidebar and
  scrolls it to the top. Opening the same thing again adds a second item. A
  page or block that does not exist yet gets an item that is listed once it
  does."
  [shown]
  (rf/dispatch (open-item shown)))


(defn remove-item!
  "Takes an item out. Taking out the last listed one closes the sidebar."
  [id]
  (rf/dispatch [::events/remove-item id]))


(defn remove-page!
  "Takes out every item that shows this page or its graph, listed or not. Taking
  out the last listed one closes the sidebar."
  [title]
  (rf/dispatch [::events/remove-page title]))


(defn replace-item!
  "Makes every item that shows `from`, listed or not, show `to`. Each keeps its
  id, its place and whether it is expanded."
  [from to]
  (rf/dispatch [::events/replace-item from to]))


(defn move-item!
  "Puts an item :before or :after another one. Anything else as `where` changes
  nothing."
  [id where other-id]
  (rf/dispatch [::events/move-item id where other-id]))


(defn toggle-item!
  "Expands or collapses an item."
  [id]
  (rf/dispatch [::events/toggle-item id]))


(defn toggle!
  "Opens a closed sidebar, closes an open one. The items stay."
  []
  (rf/dispatch [::events/toggle]))


(defn clear!
  "Closes the sidebar and takes out every item, listed or not. The width
  stays."
  []
  (rf/dispatch [::events/clear]))


(defn set-width!
  "Sets the width on a wide screen, as a percentage of the window."
  [percent]
  (rf/dispatch [::events/set-width percent]))
