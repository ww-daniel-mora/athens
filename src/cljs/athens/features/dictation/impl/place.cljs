(ns ^:no-doc athens.features.dictation.impl.place
  "Where a dictation goes, which is settled when it starts. A place is one of:

  - `{:uid :before}`: in that block, after the text `before`.
  - `{:under}`: in a new block at the end of that page or block.
  - `{:page}`: in a new block at the end of the page with that title. The page need
    not be there yet.

  Each has `:words` too, which tell the user."
  (:require
    [athens.common-db       :as common-db]
    [athens.db              :as db]
    [athens.features.editor.core :as editor]
    [athens.lib.dates.core  :as dates]
    [athens.lib.editor-elements.core :as editor-elements]
    [athens.lib.embeds.core :as embeds]
    [athens.router          :as router]
    [clojure.string         :as str]))


(def ^:private longest-quote 24)


(defn- quoted
  "The start of `text` in quotes, or its end when `end?`."
  [text end?]
  (let [text (str/trim (str/replace text #"\s+" " "))
        cut  (- (count text) longest-quote)]
    (cond
      (not (pos? cut)) (str "“" text "”")
      end?             (str "“…" (str/triml (subs text cut)) "”")
      :else            (str "“" (str/trimr (subs text 0 longest-quote)) "…”"))))


(defn- page-name
  [{:block/keys [uid] :node/keys [title]}]
  (if (= uid (:uid (dates/get-day)))
    "today’s note"
    title))


(defn- in-block
  "The place in the block `uid`, after the text `before`."
  [uid before]
  (let [page (db/get-root-parent-page (embeds/own-uid uid))]
    {:uid    uid
     :before before
     :words  (cond
               (not (str/blank? before)) (str "After " (quoted before true))
               (:node/title page)        (str "In " (page-name page))
               :else                     "At the cursor")}))


(defn- at-cursor
  "The place of the cursor, or nil when no block is edited. A cursor that Athens put
  there, and that nobody has used, does not count."
  []
  (let [element (.-activeElement js/document)
        [uid]   (editor-elements/focused)]
    (when (and uid
               (editor-elements/block-editor? element)
               (not (editor/put-by-athens? uid)))
      (in-block uid (subs (.-value element) 0 (.-selectionStart element))))))


(defn- at-end-of
  [uid]
  (let [{:keys [block/string node/title] :as shown} (common-db/get-block @db/dsdb [:block/uid uid])]
    (cond
      title  {:under uid :words (str "New block in " (page-name shown))}
      string {:under uid :words (if (str/blank? string)
                                  "New block under this one"
                                  (str "New block under " (quoted string false)))})))


(defn now
  "The place for a dictation that starts now. That is the cursor, or else the end of
  what is open, or else today's note. Takes the app state."
  [app-db]
  (or (at-cursor)
      (some-> (router/current-route-uid-compat-value app-db) at-end-of)
      {:page  (:title (dates/get-day))
       :words "New block in today’s note"}))
