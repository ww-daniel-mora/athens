(ns athens.features.page-history.core
  "The history of a page: how it was after each change, played like a film.

  The changes have numbers. 1 is the first, and 0 is the page before it. The server
  has the versions, and this fetches those that are about to be shown.

  Athens saves the text of a block, not the keys that somebody pressed. Playing a
  change shows the shortest way to type it.

  At most one page shows its history. A command does nothing while none does. A view
  that calls a question updates when the answer changes."
  (:require
    [athens.features.page-history.impl.events :as events]
    [athens.features.page-history.impl.subs :as subs]
    [athens.features.people.core :as people]
    [re-frame.core :as rf]))


;; Questions

(defn title
  "Returns the name of the page that shows its history. Returns nil when none does,
  and when the reader has gone to another page."
  []
  @(rf/subscribe [::subs/title]))


(defn status
  "Returns `:loading`, `:failed`, `:empty` when no change to the page is known, or
  `:ready`."
  []
  @(rf/subscribe [::subs/status]))


(defn changes
  "Returns the changes, oldest first, as `{:time :author}` maps. `:time` is in
  milliseconds. `:author` is a name, or nil when it is not known."
  []
  (mapv (fn [{:version/keys [time user]}] {:time time :author (people/name-of user)})
        @(rf/subscribe [::subs/versions])))


(defn position
  "Returns the number of the change that the page is at. While a change plays, this is
  between two numbers."
  []
  @(rf/subscribe [::subs/position]))


(defn page
  "Returns the page as it was, as `{:number :title :lines :cursor}`, or nil until the
  first version is there.

  `:number` is the change that is shown. It can be behind `position` for a moment, while
  a version is on its way.

  `:lines` are the blocks from top to bottom, as `{:uid :depth :key :text}` maps.
  `:key` is the name of a property, and nil for other blocks. Comments and reactions
  are left out.

  `:cursor` is where the author wrote, as `{:uid :caret}`. It is nil when the block is
  gone."
  []
  @(rf/subscribe [::subs/page]))


(defn playing?
  "Checks whether the changes are playing."
  []
  @(rf/subscribe [::subs/playing?]))


(defn speed
  "Returns how fast the changes play: 1, 2, or 4."
  []
  @(rf/subscribe [::subs/speed]))


;; Commands

(defn open!
  "Goes to the page with this name and shows its history, at its last change."
  [title]
  (rf/dispatch [::events/open title]))


(defn close!
  "Shows the page itself again."
  []
  (rf/dispatch [::events/close]))


(defn go-to!
  "Stops playing and goes to the change with this number."
  [n]
  (rf/dispatch [::events/go-to n]))


(defn play!
  "Plays the changes from here on, and from the start when this is the last one."
  []
  (rf/dispatch [::events/play]))


(defn pause!
  "Stops playing, at the end of the change that was playing."
  []
  (rf/dispatch [::events/pause]))


(defn faster!
  "Doubles the speed. After 4 comes 1."
  []
  (rf/dispatch [::events/faster]))


(defn restore!
  "Makes the page what it was after this change, and closes the history. This is one
  edit, and one step to undo.

  The page keeps its name. A block keeps the comments and reactions it has. A block
  that has since moved to another page stays there, and this page gets a copy."
  []
  (rf/dispatch [::events/restore]))
