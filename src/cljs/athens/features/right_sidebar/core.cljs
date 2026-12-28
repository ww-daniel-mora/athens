(ns athens.features.right-sidebar.core
  "The right sidebar: a list of pages, blocks, and graphs beside the page.

  Each user has their own sidebar. Athens saves it in the graph, so it is the
  same on every device.

  A target is what an item shows: `[:page title]`, `[:graph title]` or
  `[:block uid]`. An item is one entry in the list. Its `:id` identifies it,
  because two items can show the same target.

  Each command is one step to undo. A command changes nothing when it gets an
  unknown id or another kind of target. The event log names a command
  `:right-sidebar/` plus the function name without the `!`."
  (:require
    [athens.features.graph.core :as graph]
    [athens.features.people.core :as people]
    [athens.features.right-sidebar.impl.events :as events]
    [athens.features.right-sidebar.impl.subs :as subs]
    [re-frame.core :as rf]))


;; Questions. Inside a view, the view follows the answer.

(defn open?
  "Checks whether the sidebar is open.
  A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::subs/open?]))


(defn items
  "Returns the items from top to bottom, as `{:id :shows :expanded?}` maps.
  `:shows` is the target.

  Leaves out an item while its page or block does not exist. The item returns
  when the page or block does.

  A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::subs/items]))


(defn saved-count
  "Returns how many items the user has, also those that `items` leaves out or that are
  not in the browser yet. It rises when someone opens an item, and not when one loads.
  A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::subs/saved]))


(defn loading?
  "Checks whether the browser still waits for what the user saved. Until then the
  sidebar looks closed and empty.
  A view that calls this updates when the answer changes."
  []
  (graph/loading? :page (people/page (people/me))))


(defn shows?
  "Checks whether an item shows this target.
  A view that calls this updates when the answer changes."
  [shown]
  (boolean (some #(= shown (:shows %)) (items))))


(defn width
  "Returns the width on a wide screen, as a percentage of the window. The default
  is 32.
  A view that calls this updates when the answer changes."
  []
  @(rf/subscribe [::subs/width]))


(defn inside?
  "Checks whether a DOM element is the sidebar or is inside it. Returns false for
  nil."
  [element]
  (boolean (some-> element (.closest "#right-sidebar"))))


;; Commands

(defn open-item
  "Returns the event that `open-item!` dispatches, for an event handler to use as
  an effect."
  [shown]
  [::events/open-item shown])


(defn open-item!
  "Adds an expanded item for this target at the top, opens the sidebar, and
  scrolls to the top. Adds a second item when the sidebar already shows the target."
  [shown]
  (rf/dispatch (open-item shown)))


(defn remove-item!
  "Removes an item. Closes the sidebar when no items are left."
  [id]
  (rf/dispatch [::events/remove-item id]))


(defn remove-page!
  "Removes every item that shows this page or its graph. Closes the sidebar when
  no items are left."
  [title]
  (rf/dispatch [::events/remove-page title]))


(defn replace-item!
  "Makes every item that shows the target `from` show the target `to`. Each item
  keeps its id, its place, and its expanded state."
  [from to]
  (rf/dispatch [::events/replace-item from to]))


(defn move-item!
  "Moves an item next to another item. `where` is `:before` or `:after`."
  [id where other-id]
  (rf/dispatch [::events/move-item id where other-id]))


(defn toggle-item!
  "Expands a collapsed item, or collapses an expanded one."
  [id]
  (rf/dispatch [::events/toggle-item id]))


(defn toggle!
  "Opens a closed sidebar, or closes an open one. Keeps the items."
  []
  (rf/dispatch [::events/toggle]))


(defn clear!
  "Closes the sidebar and removes every item. Keeps the width."
  []
  (rf/dispatch [::events/clear]))


(defn set-width!
  "Sets the width on a wide screen, as a percentage of the window."
  [percent]
  (rf/dispatch [::events/set-width percent]))
