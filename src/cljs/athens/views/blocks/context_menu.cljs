(ns athens.views.blocks.context-menu
  (:require
    [athens.common.utils :as common.utils]
    [athens.db :as db]
    [athens.listeners :as listeners]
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
                         (str "((" uid "))")
                         (->> (map (fn [uid] (str "((" uid "))\n")) selected-items)
                              (string/join "")))]
    (copy-to-clipboard! data)
    (toast (clj->js {:title (if (> (count selected-items) 1)
                              "Copied refs to clipboard"
                              "Copied ref to clipboard")}))))


(defn handle-copy-unformatted
  "If copying only a single block, dissoc children to not copy subtree."
  [^js uid]
  ;; Plain deref, not rf/subscribe - see handle-copy-refs above.
  (let [uids (select-subs/items-value @rf-db/app-db)]
    (if (empty? uids)
      (let [block (dissoc (db/get-block [:block/uid uid]) :block/children)
            data  (listeners/blocks-to-clipboard-data 0 block true)]
        (copy-to-clipboard! data))
      (let [data (->> (map #(db/get-block [:block/uid %]) uids)
                      (map #(listeners/blocks-to-clipboard-data 0 % true))
                      (apply str))]
        (copy-to-clipboard! data))))
  (toast (clj->js {:title "Copied content to clipboard" :status "success"})))


(defn handle-click-comment
  ;; Always a "start a brand-new thread" entry point (the context menu
  ;; has no notion of an existing thread to reply to) - generates the new
  ;; thread's uid here, client-side, rather than passing a nil sentinel -
  ;; see athens.views.comments.core's :comment/show-editor docstring for
  ;; why.
  [e uid]
  (rf/dispatch [:comment/show-editor uid (common.utils/gen-block-uid)])
  (.. e preventDefault))


