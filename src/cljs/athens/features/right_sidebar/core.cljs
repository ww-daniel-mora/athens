(ns athens.features.right-sidebar.core
  "The right sidebar: a list of pages, blocks and graphs kept beside the page.

  It is saved with the user, so it is the same on each of their devices.
  This namespace is all that other code may use; `impl` can change at any time.

  What a sidebar shows is written as [:page title], [:graph title] or
  [:block uid]. An item is one entry in the list, and has an :id of its own.
  A command that is given another kind, or an id that is no item's, changes
  nothing."
  (:require
    [athens.features.right-sidebar.impl.events :as events]
    [athens.features.right-sidebar.impl.subs]
    [re-frame.core :as rf]))


;; Questions. Inside a view, the view follows the answer.

(defn open?
  "Whether the sidebar is switched on."
  []
  @(rf/subscribe [:right-sidebar/open?]))


(defn items
  "The items from top to bottom, as {:id :shows :expanded?}. One whose page or
  block does not exist is not listed, but is kept: it is listed again when that
  is back, unless a command has taken it out meanwhile. A saved item of a kind
  not known here is not listed either."
  []
  @(rf/subscribe [:right-sidebar/items]))


(defn shows?
  "Whether an item shows this."
  [shown]
  (boolean (some #(= shown (:shows %)) (items))))


(defn width
  "The width on a wide screen, as a percentage of the window."
  []
  @(rf/subscribe [:right-sidebar/width]))


;; Commands. Each is one edit of the graph: all of it happens, or none.

(defn open-item
  "The event that puts this on top and opens the sidebar, for event handlers.
  Other code calls open-item!."
  [shown]
  [::events/open-item shown])


(defn open-item!
  "Puts this on top and opens the sidebar."
  [shown]
  (rf/dispatch (open-item shown)))


(defn remove-item!
  "Takes an item out. Removing the last one closes the sidebar."
  [id]
  (rf/dispatch [::events/remove-item id]))


(defn remove-page!
  "Takes out every item that shows this page or its graph."
  [title]
  (rf/dispatch [::events/remove-page title]))


(defn replace-item!
  "Makes the items that show `from` show `to`, where they are."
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
  "Closes the sidebar and takes out all items."
  []
  (rf/dispatch [::events/clear]))


(defn set-width!
  "Sets the width on a wide screen, as a percentage of the window."
  [percent]
  (rf/dispatch [::events/set-width percent]))
