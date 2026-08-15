(ns athens.views.blocks.autocomplete-slash
  (:require
    ["/components/Block/Autocomplete" :refer [Autocomplete AutocompleteButton]]
    [athens.autosize :as autosize]
    [athens.events.inline-search :as inline-search.events]
    [athens.subs.inline-search :as inline-search.subs]
    [athens.views.blocks.textarea-keydown :as textarea-keydown]
    [re-frame.core :as rf]
    [reagent.core :as r]
    [reagent.ratom :as ratom]))


(defn slash-item-click
  "Clicking an autocomplete item blurs the textarea first (mousedown fires,
  and moves focus, before click does), and that blur's save-fn can
  re-render the textarea before the click handler runs here - a raw
  document.querySelector for it can then return null or a stale node (see
  athens.autosize's own docstring: this exact race is why :editing/focus
  moved off querySelector already). Use the synchronous node registry
  instead, so this always resolves the actually-current textarea.

  auto-complete-slash itself now writes through the block's own controlled
  :value (state-hooks' update-fn, see textarea-keydown/replace-range!)
  rather than document.execCommand, so unlike before, this doesn't strictly
  need focus to work correctly - kept anyway so the user can keep typing
  right where they left off instead of needing to click back in."
  [block state-hooks item]
  (let [block-uid (:block/uid block)
        target    (autosize/registered-node (str "editable-uid-" block-uid))]
    (when target
      (.focus target)
      (textarea-keydown/auto-complete-slash block-uid state-hooks target item))))


(defn slash-menu-el
  [block _state-hooks last-event]
  (let [block-uid             (:block/uid block)
        inline-search-type    (rf/subscribe [::inline-search.subs/type block-uid])
        inline-search-index   (rf/subscribe [::inline-search.subs/index block-uid])
        inline-search-results (rf/subscribe [::inline-search.subs/results block-uid])
        open?                 (ratom/reaction (= @inline-search-type :slash))]
    (fn [block state-hooks _last-event _state]
      [:> Autocomplete {:event   @last-event
                        :isOpen  @open?
                        :onClose #(when @open?
                                    (rf/dispatch [::inline-search.events/close! block-uid]))}
       (when @open?
         (doall
           (for [[i [text icon _expansion kbd _pos :as item]] (map-indexed list @inline-search-results)]
             [:> AutocompleteButton {:key      text
                                     :id       (str "dropdown-item-" i)
                                     :command  kbd
                                     :isActive (when (= i @inline-search-index) "isActive")
                                     :onClick  (fn [_] (slash-item-click block state-hooks item))}
              [:<>
               [(r/adapt-react-class icon) {:boxSize 6 :mr 3 :ml 0}]
               text]])))])))
