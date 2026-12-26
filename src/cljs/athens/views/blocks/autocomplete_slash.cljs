(ns athens.views.blocks.autocomplete-slash
  (:require
    ["/components/Block/Autocomplete" :refer [Autocomplete AutocompleteButton]]
    ["@chakra-ui/react" :refer [Text]]
    [athens.editor-elements :as editor-elements]
    [athens.events.inline-search :as inline-search.events]
    [athens.subs.inline-search :as inline-search.subs]
    [athens.views.blocks.textarea-keydown :as textarea-keydown]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db]
    [reagent.core :as r]
    [reagent.ratom :as ratom]))


(defn slash-item-click
  "Puts what `item` stands for in the block, and the caret back in its editor.

  The press blurs the editor, and saving on blur can replace it before the click
  gets here. So this asks for the editor that is mounted now."
  [block state-hooks item]
  (let [block-uid (:block/uid block)
        target    (editor-elements/editor block-uid)]
    (when target
      (.focus target)
      ;; A plain, one-off deref, not rf/subscribe - this onClick handler
      ;; only fires later, imperatively, outside any Reagent render pass,
      ;; same reasoning as textarea-keydown/textarea-key-down's own db
      ;; deref (see that function's docstring). auto-complete-slash's
      ;; 5-arg arity ignores it (kept only to disambiguate cljs's
      ;; arity-by-count dispatch from its 4-arg keyboard-event arity).
      (textarea-keydown/auto-complete-slash @rf-db/app-db block-uid state-hooks target item))))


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
         (let [results  @inline-search-results
               sections (cons nil (map #(get % 5) results))]
           (doall
             (for [[i [text icon _expansion kbd _pos section :as item] prev-section]
                   (map list (range) results sections)]
               [:<> {:key (str i "-" text)}
                ;; A section label (e.g. "Your types") before the first item
                ;; of each section. Not an item itself, so keyboard indexes
                ;; over the results are unaffected.
                (when (and section (not= section prev-section))
                  [:> Text {:textStyle "overline" :color "foreground.secondary" :px 3 :pt 2 :pb 1}
                   section])
                [:> AutocompleteButton {:id          (str "dropdown-item-" i)
                                        :command     kbd
                                        :isActive    (when (= i @inline-search-index) "isActive")
                                        :onClick     (fn [_] (slash-item-click block state-hooks item))}
                 [:<>
                  [(r/adapt-react-class icon) {:boxSize 6 :mr 3 :ml 0}]
                  text]]]))))])))
