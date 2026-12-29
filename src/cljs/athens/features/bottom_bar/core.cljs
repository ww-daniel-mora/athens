(ns athens.features.bottom-bar.core
  "The bar at the bottom of the screen: the editing bar, the navigation bar, or the bar that
  a theme has there.

  The navigation bar leads to today's page, search, notifications, and the menu.
  The editing bar stands in for the keys that an on-screen keyboard does not have.")


(defn bar
  "Returns the bar at the bottom of the screen: `:editing`, `:navigation`,
  `:parts`, or nil.

  Takes a map:

  - `:coarse?`: whether the pointer is coarse.
  - `:narrow?`: whether the screen is narrow.
  - `:editing-block?`: whether a block is being edited.
  - `:parts?`: whether the theme has parts of the menus at the bottom of a wide screen.

  Returns `:editing` while a block is edited with a coarse pointer, at any width.
  Returns `:navigation` on any other narrow screen. On any other wide screen it returns
  `:parts` when the theme has some there, and else nil."
  [{:keys [coarse? narrow? editing-block? parts?]}]
  (cond
    (and coarse? editing-block?) :editing
    narrow?                      :navigation
    parts?                       :parts))


(defn today?
  "Checks whether the screen shows today.

  Takes the current place as `{:route-name :page-uid :page-title :feed-start}`, and
  today's page as `{:uid :title}`. `:feed-start` is the uid of the day at the top of
  the daily notes feed, nil while the feed is empty. Today is that feed, unless it
  starts at another day, and today's own page."
  [{:keys [route-name page-uid page-title feed-start]} {:keys [uid title]}]
  (or (and (= :home route-name)
           (contains? #{nil uid} feed-start))
      (and (some? page-uid) (= uid page-uid))
      (and (some? page-title) (= title page-title))))


(defn in-editing-bar?
  "Checks whether `element` is in the editing bar, which acts on the block being
  edited."
  [element]
  (some? (.closest element ".editing-bar")))
