(ns athens.views.blocks.context-menu
  (:require
    [athens.common.utils :as common.utils]
    [athens.features.copy-text.core :as copy-text]
    [athens.features.graph.core :as graph]
    [athens.lib.embeds.core     :as embeds]
    [athens.lib.links.core :as links]
    [athens.subs.selection :as select-subs]
    [athens.util :refer [toast copy-to-clipboard!]]
    [clojure.string :as string]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db]))


(defn handle-copy-refs
  "Plain deref, not rf/subscribe - this is wired as a single imperative
  :onClick handler (block-menu in blocks/core.cljs), never a Reagent
  render pass, so there's no reaction for subscribe to attach to. See
  athens.views.blocks.textarea-keydown/textarea-key-down's own docstring
  for the full reasoning (first fixed there)."
  [_ uid]
  (let [selected-items (select-subs/items-value @rf-db/app-db)
        ;; use this when using datascript-transit
        ;; uids (map (fn [x] [:block/uid x]) selected-items)
        ;; blocks (d/pull-many @db/dsdb '[*] ids)
        data           (if (empty? selected-items)
                         (links/block-ref uid)
                         (->> (map (fn [uid] (str (links/block-ref uid) "\n")) selected-items)
                              (string/join "")))]
    (copy-to-clipboard! data)
    (toast (clj->js {:title (if (> (count selected-items) 1)
                              "Copied refs to clipboard"
                              "Copied ref to clipboard")}))))


(defn handle-copy-unformatted
  "Copies the selected blocks, or the block `uid` alone when none is selected. Waits
  for what is not here yet."
  [^js uid]
  ;; Plain deref, not rf/subscribe - see handle-copy-refs above.
  (let [selected (map embeds/own-uid (select-subs/items-value @rf-db/app-db))
        uid      (embeds/own-uid uid)
        alone?   (empty? selected)]
    (graph/when-here!
      (if alone? [[:heading uid]] (map #(vector :tree %) selected))
      (fn []
        (copy-to-clipboard! (if alone? (copy-text/plain-block uid) (copy-text/plain selected)))
        (toast (clj->js {:title "Copied content to clipboard" :status "success"})))
      #(toast (clj->js {:id          "not-copied"
                        :status      "warning"
                        :title       "Not copied: a part of this is not here yet"
                        :description "Try again when there is a connection."})))))


(defn handle-click-comment
  ;; Always a "start a brand-new thread" entry point (the context menu
  ;; has no notion of an existing thread to reply to) - generates the new
  ;; thread's uid here, client-side, rather than passing a nil sentinel -
  ;; see athens.views.comments.core's :comment/show-editor docstring for
  ;; why.
  [e uid]
  (rf/dispatch [:comment/show-editor uid (common.utils/gen-block-uid)])
  (.. e preventDefault))
