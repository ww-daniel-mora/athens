(ns ^:no-doc athens.features.page-history.view
  "The history of a page on screen, in place of the page. Only the page frame uses
  this."
  (:require
    ["/components/Layout/BackCloses" :refer [BackCloses]]
    ["/components/Page/Page" :refer [Page PageBody PageHeader PageOverline PageTitle]]
    ["/components/PageHistory/HistoryLine" :refer [HistoryLine HistoryLines]]
    ["/components/PageHistory/HistoryPlayer" :refer [HistoryPlayer]]
    ["@chakra-ui/react" :refer [Button Center Spinner Text VStack]]
    [athens.features.page-history.core :as page-history]
    [athens.lib.dates.core :as dates]
    [athens.parse-renderer :as parse-renderer]
    [reagent.core :as r]))


;; White text is readable on each.
(def ^:private colors ["#b3421e" "#0b7a75" "#6b46c1" "#1d5fad" "#a3276f" "#5c6b00"])


(defn- author-name
  [author]
  (or author "Someone"))


(defn- author-colors
  [changes]
  (zipmap (distinct (map :author changes)) (cycle colors)))


(defn- runs
  "What the strip under the slider shows: each change while they can be told apart,
  else those of one author in a row as one."
  [changes author->color]
  (->> changes
       (map :author)
       (#(if (< (count %) 60) (map list %) (partition-by identity %)))
       (map (fn [authors] {:color (author->color (first authors)) :length (count authors)}))))


(defn- line
  [{:keys [uid depth key text]} cursor]
  [:> HistoryLine {:uid uid :depth depth :label key :cursor cursor}
   (when-not cursor
     [parse-renderer/parse-and-render text uid])])


(defn- player
  []
  (let [changes  (page-history/changes)
        colors   (author-colors changes)
        position (page-history/position)
        at       (js/Math.ceil position)
        {:keys [time author]} (get changes (dec at))]
    [:> HistoryPlayer
     {:count      (count changes)
      :position   position
      :runs       (runs changes colors)
      :when       (cond (zero? at) "Before the first change"
                        time       (dates/timestamp-string time)
                        :else      "Time not known")
      :who        (if (zero? at) "" (author-name author))
      :isPlaying  (page-history/playing?)
      :speed      (page-history/speed)
      :canRestore (and (< 0 at (count changes)) (= at (:number (page-history/page))))
      :onGoTo     page-history/go-to!
      :onPlay     page-history/play!
      :onPause    page-history/pause!
      :onFaster   page-history/faster!
      :onRestore  page-history/restore!
      :onDone     page-history/close!}]))


(defn- old-page
  []
  (let [{:keys [title lines cursor]} (page-history/page)
        changes (page-history/changes)
        {:keys [author]} (get changes (dec (js/Math.ceil (page-history/position))))]
    [:<>
     [:> PageHeader
      [:> PageOverline "Page history"]
      [:> PageTitle (or title (page-history/title))]]
     [:> PageBody
      [:> HistoryLines
       (for [{:keys [uid text] :as shown} lines]
         ^{:key uid}
         [line shown (when (= uid (:uid cursor))
                       {:text text :caret (:caret cursor) :name (author-name author) :color ((author-colors changes) author)})])]]]))


(defn- message
  [& content]
  [:> Center {:flex 1 :p 8}
   (into [:> VStack {:gap 4}]
         (conj (vec content) [:> Button {:onClick page-history/close!} "Back to the page"]))])


(defn page
  "The history that is open. Leaving the page closes it."
  []
  (r/create-class
    {:display-name           "page-history"
     :component-will-unmount page-history/close!
     :reagent-render
     (fn []
       [:> Page {:class "page-history" :flex 1 :pt "1.75rem"}
        [:> BackCloses {:open true :onClose page-history/close!}]
        (case (page-history/status)
          :failed  [message [:> Text "The history of this page could not be loaded."]]
          :empty   [message [:> Text "No changes to this page are known yet."]]
          :loading [:> Center {:flex 1} [:> Spinner {:aria-label "Loading"}]]
          [:<>
           (if (page-history/page)
             [old-page]
             [:> Center {:flex 1} [:> Spinner {:aria-label "Loading"}]])
           [player]])])}))
