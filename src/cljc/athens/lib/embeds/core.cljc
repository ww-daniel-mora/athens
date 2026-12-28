(ns athens.lib.embeds.core
  "Tells a block that is shown inside an embed from the same block elsewhere on the
  page. Inside an embed, a block goes by another uid on screen.

  A block's own uid is the one that the graph and other people know it by."
  (:require
    [clojure.walk :as walk]))


(defn- parts
  "`[own-uid embed-id]` of `uid`."
  [uid]
  (or (some->> uid
               (re-find #"^(.+)-embed-(.+)")
               rest
               vec)
      [uid nil]))


(defn own-uid
  "Returns a block's own uid, wherever the block is shown. `uid` is its own uid or
  one from `inside`. Returns nil when `uid` is nil.

  A block's own uid must not have `-embed-` between other characters. What is before
  that would be taken for the uid."
  [uid]
  (first (parts uid)))


(defn embed-of
  "Returns the id of the embed that `uid` belongs to, as text. Returns nil when
  `uid` is a block's own uid, and when it is nil."
  [uid]
  (second (parts uid)))


(defn inside
  "Returns the uid that a block goes by inside the embed `embed-id`, whose text must
  not be empty. `uid` is the block's own uid, or the one that it has in another embed.

  Outside an embed `embed-id` is nil or false. Then this returns the block's own uid.
  Returns nil when `uid` is nil."
  [uid embed-id]
  (when-some [own (own-uid uid)]
    (cond-> own
      embed-id (str "-embed-" embed-id))))


(defn all-inside
  "Returns `block` and all blocks under it, as the embed `embed-id` shows them: each
  has its uid from `inside`. All else stays as it is. With nil for `embed-id`, each has
  its own uid.

  A block is each map with a `:block/uid`, at any depth, such as `block` itself, a
  child, or a property. Returns nil when `block` is nil."
  [block embed-id]
  (walk/postwalk (fn [x]
                   (cond-> x
                     (and (map? x) (contains? x :block/uid)) (update :block/uid inside embed-id)))
                 block))
