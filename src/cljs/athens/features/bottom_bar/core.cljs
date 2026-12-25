(ns athens.features.bottom-bar.core
  "The bar at the bottom of the screen: the editing bar or the navigation bar.

  The navigation bar leads to today's page, search, notifications, and the menu.
  The editing bar stands in for the keys that a phone does not have.")


(defn bar
  "Returns the bar at the bottom of the screen: `:editing`, `:navigation` or nil.

  Takes a map:

  - `:coarse?`: whether the pointer is coarse.
  - `:narrow?`: whether the screen is narrow.
  - `:editing-block?`: whether a block is being edited.

  Returns `:editing` while a block is edited with a coarse pointer, at any width.
  Returns `:navigation` on any other narrow screen. Returns nil on any other wide
  screen."
  [{:keys [coarse? narrow? editing-block?]}]
  (cond
    (and coarse? editing-block?) :editing
    narrow?                      :navigation))


(defn today?
  "Checks whether the screen shows today.

  Takes the current place as `{:route-name :page-uid :page-title}`, and today's
  page as `{:uid :title}`. Today is the daily notes feed and today's own page."
  [{:keys [route-name page-uid page-title]} {:keys [uid title]}]
  (or (= :home route-name)
      (and (some? page-uid) (= uid page-uid))
      (and (some? page-title) (= title page-title))))


(defn unread-label
  "Returns the text of the badge for `n` unread notifications. Returns nil for
  zero, and `99+` for more than 99."
  [n]
  (when (pos? n)
    (if (> n 99) "99+" (str n))))
