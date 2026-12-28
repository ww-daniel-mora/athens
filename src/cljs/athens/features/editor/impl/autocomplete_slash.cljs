(ns ^:no-doc athens.features.editor.impl.autocomplete-slash
  (:require
    ["/components/Block/Autocomplete" :refer [Autocomplete AutocompleteButton]]
    ["@chakra-ui/react" :refer [Text]]
    [athens.features.editor.impl.inline-search-events :as inline-search.events]
    [athens.features.editor.impl.inline-search-subs :as inline-search.subs]
    [athens.features.editor.impl.keydown :as textarea-keydown]
    [re-frame.core :as rf]
    [reagent.core :as r]
    [reagent.ratom :as ratom]))


(defn slash-menu-el
  [block _state-hooks last-event]
  (let [block-uid             (:block/uid block)
        inline-search-type    (rf/subscribe [::inline-search.subs/type block-uid])
        inline-search-index   (rf/subscribe [::inline-search.subs/index block-uid])
        inline-search-results (rf/subscribe [::inline-search.subs/results block-uid])
        open?                 (ratom/reaction (= @inline-search-type :slash))]
    (fn [_block state-hooks _last-event _state]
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
                                        :onClick     (fn [_] (textarea-keydown/pick! block-uid state-hooks item))}
                 [:<>
                  [(r/adapt-react-class icon) {:boxSize 6 :mr 3 :ml 0}]
                  text]]]))))])))
