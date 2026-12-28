(ns ^:no-doc athens.features.editor.impl.autocomplete-search
  (:require
    ["/components/Block/Autocomplete" :refer [Autocomplete AutocompleteButton]]
    ["@chakra-ui/react" :refer [Text]]
    [athens.features.editor.impl.inline-search-events :as inline-search.events]
    [athens.features.editor.impl.inline-search-subs :as inline-search.subs]
    [athens.features.editor.impl.keydown :as textarea-keydown]
    [clojure.string :as string]
    [re-frame.core :as rf]))


(defn inline-search-el
  [block _state-hooks last-event]
  (let [block-uid             (:block/uid block)
        inline-search-type    (rf/subscribe [::inline-search.subs/type block-uid])
        inline-search-index   (rf/subscribe [::inline-search.subs/index block-uid])
        inline-search-results (rf/subscribe [::inline-search.subs/results block-uid])
        inline-search-query   (rf/subscribe [::inline-search.subs/query block-uid])]
    (fn [block state-hooks _last-event _state]
      (let [is-open (some #(= % @inline-search-type) [:page :block :hashtag :template :property])]
        [:> Autocomplete {:event   @last-event
                          :isOpen  is-open
                          :onClose #(when is-open
                                      (rf/dispatch [::inline-search.events/close! block-uid]))}
         (when is-open
           (if (or (string/blank? @inline-search-query)
                   (empty? @inline-search-results))
             [:> Text {:py        "0.4rem"
                       :px        "0.8rem"
                       :fontStyle "italics"}
              (str "Search for a " (symbol @inline-search-type))]
             (doall
               (for [[i {:keys [node/title block/string block/uid text] :as result}] (map-indexed list @inline-search-results)]
                 [:> AutocompleteButton {:key      (str "inline-search-item" uid)
                                         :isActive (= i @inline-search-index)
                                         :onClick  (fn [_]
                                                     (textarea-keydown/pick! (:block/uid block) state-hooks result))
                                         :id       (str "inline-search-item" uid)}
                  (or text title string)]))))]))))
