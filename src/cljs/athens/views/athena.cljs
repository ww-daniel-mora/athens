(ns athens.views.athena
  (:require
    ["/components/Icons/Icons" :refer [PageAddIcon XmarkIcon ArrowRightIcon]]
    ["/components/Layout/BackCloses" :refer [BackCloses]]
    ["@chakra-ui/react" :refer [Dialog VStack Button CloseButton IconButton Input HStack Heading Text Box]]
    [athens.common.logging :as log]
    [athens.common.utils :as utils]
    [athens.db           :as db :refer [search-in-block-content search-exact-node-title search-in-node-title]]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.patterns     :as patterns]
    [athens.router       :as router]
    [athens.subs]
    [athens.util         :refer [scroll-into-view]]
    [clojure.string      :as str]
    [goog.dom            :refer [getElement]]
    [goog.events         :as events]
    [re-frame.core       :as rf :refer [subscribe dispatch]]
    [reagent.core        :as r])
  (:import
    (goog.events
      KeyCodes)))


;; Utilities


(defn highlight-match
  [query txt]
  (if-not query
    txt
    (map-indexed (fn [i part]
                   (if (= part query)
                     [:> Text {:as           "span"
                               :background   "interaction.surface.hover"
                               :color        "foreground.primary"
                               :borderRadius "sm"
                               :py           0
                               :px           0.25
                               :key i} part]
                     part))
                 (patterns/split-on txt query))))


(defn create-search-handler
  [state]
  (fn [query]
    (if (str/blank? query)
      (reset! state {:index   0
                     :query   nil
                     :results []})
      (reset! state {:index   0
                     :query   query
                     :results (vec
                                (concat
                                  [(search-exact-node-title query)]
                                  (search-in-node-title query 20 true)
                                  (search-in-block-content query)))}))))


(defn key-down-handler
  [e state]
  (let [key                           (.. e -keyCode)
        shift?                        (.. e -shiftKey)
        {:keys [index query results]} @state
        item                          (get results index)
        navigate-uid                  (or (:block-search/navigate-uid item)
                                          (:block/uid item))]
    (cond
      (= KeyCodes.ENTER key) (cond
                               ;; if page doesn't exist, create and open
                               (and (zero? index) (nil? item))
                               (let [block-uid (utils/gen-block-uid)]
                                 (dispatch [:athena/toggle])
                                 (log/debug "athena key down" (pr-str {:block-uid block-uid
                                                                       :title     query}))
                                 (dispatch [:page/new {:title     query
                                                       :block-uid block-uid
                                                       :shift?    shift?
                                                       :source    :athena}]))
                               ;; if shift: open in right-sidebar
                               shift?
                               (do (dispatch [:athena/toggle])
                                   (let [title (:node/title item)]
                                     (right-sidebar/open-item! (if title
                                                                 [:page title]
                                                                 [:block navigate-uid]))))
                               ;; else open in main view
                               :else
                               (let [title (:node/title item)]
                                 (dispatch [:athena/toggle])
                                 (if title
                                   (router/navigate-page title)
                                   (router/navigate-uid navigate-uid))
                                 (dispatch [:editing/opened [:editing/uid navigate-uid]])))

      (= key KeyCodes.UP)
      (do
        (.. e preventDefault)
        (swap! state update :index #(dec (if (zero? %) (count results) %)))
        (let [cur-index (:index @state)
              ;; Search input box
              input-el  (.. e -target)
              ;; Get the result list container which is the last element child
              ;; of the whole athena component. Dialog.Content (v3, via Ark UI)
              ;; renders a <div>, not the old Chakra v2 <section> - a tag-
              ;; qualified closest() silently matched nothing post-migration.
              result-el (.. input-el (closest ".athena-modal") -lastElementChild)
              ;; Get next element in the result list
              next-el   (nth (array-seq (.. result-el -children)) cur-index)]
          ;; Check if next el is beyond the bounds of the result list and scroll if so
          (scroll-into-view next-el result-el (not= cur-index (dec (count results))))))

      (= key KeyCodes.DOWN)
      (do
        (.. e preventDefault)
        (swap! state update :index #(if (= % (dec (count results))) 0 (inc %)))
        (let [cur-index (:index @state)
              input-el  (.. e -target)
              result-el (.. input-el (closest ".athena-modal") -lastElementChild)
              next-el   (nth (array-seq (.. result-el -children)) cur-index)]
          (scroll-into-view next-el result-el (zero? cur-index))))

      :else nil)))


;; Components


(defn result-el
  [{:keys [title preview prefix icon query on-click on-hover active?]}]
  [:> Button {:variant "ghost"
              :justifyContent "flex-start"
              :fontWeight "normal"
              :display "flex"
              :height "auto"
              :textAlign "start"
              :flexDirection "row"
              :px 3
              :py 3
              ;; v3 has no isActive prop - _active (this app's own ghost-variant
              ;; recipe, theme.js) matches &:is(:active, [data-active]), so a
              ;; persistent data-active attribute is the real v3 equivalent of
              ;; v2's isActive boolean, same pattern as Autocomplete.tsx's
              ;; AutocompleteButton.
              :data-active (or active? nil)
              :onClick on-click
              ;; Hover moves the keyboard selection instead of adding a second
              ;; highlight, so exactly one row shows what Enter will open.
              ;; mousemove (not mouseenter) so scrolling under a still pointer
              ;; doesn't steal the selection.
              :onMouseMove (when-not active? on-hover)
              :_hover (when on-hover {:bg "transparent"})
              :css {"span.icon:last-child" {:ml "auto"
                                            :mr "1rem"
                                            :marginBlock "-0.2rem"
                                            :alignItems "center"
                                            :fontSize "1.5em"
                                            :alignSelf "center"}}}
   [:> VStack {:align "stretch"
               :gap 1
               :overflow "hidden"}
    [:> Heading {:as "h4"
                 :size "sm"}
     (when prefix
       [:> Text {:as "span"
                 :textTransform "uppercase"
                 :color "foreground.secondary"
                 :fontSize "xs"
                 :letterSpacing "0.1ch"
                 :mr "1ch"} prefix])
     (highlight-match query title)]
    (when preview
      [:> Text {:color "foreground.secondary"
                :textOverflow "ellipsis"
                :overflow "hidden"} (highlight-match query preview)])]
   ;; v3's Button has no rightIcon prop (v2-only) - a trailing child achieves
   ;; the same look; the icon itself is real Chakra `Icon`, which renders an
   ;; <svg>, not the <span> v2's own rightIcon wrapping produced, so it's
   ;; wrapped in a real span here to keep matching the :css rule above.
   (when icon
     [:> Box {:as "span" :className "icon"} icon])])


(defn results-el
  [state]
  (let [no-query? (str/blank? (:query @state))
        recent-items @(subscribe [:athena/get-recent])]
    [:<> [:> HStack {:fontSize "sm"
                     :px 6
                     :py 2
                     :color "foreground.secondary"
                     :borderTop "1px solid"
                     :borderColor "separator.divider"
                     :justifyContent "space-between"}
          [:> Heading {:size "xs"}
           (if no-query? "Recent" "Results")]
          ;; There is no shift key to press without a keyboard.
          [:> Text {:css {"@media (pointer: coarse)" {:display "none"}}}
           "Press "
           [:kbd "shift + enter"]
           " to open in right sidebar."]]
     (when no-query?
       [:> VStack {:align "stretch"
                   :gap 1
                   :borderTopWidth "1px"
                   :borderTopStyle "solid"
                   :borderColor "separator.divider"
                   :p 4
                   :overflowY "auto"
                   :css {"@supports (overflow-y: overlay)" {:overflowY "overlay"}}
                   :_empty {:display "none"}}
        (doall
          (for [[i x] (map-indexed list recent-items)]
            (when x
              (let [{:keys [query :node/title :block/string]} x]
                [result-el {:key      i
                            :title title
                            :query query
                            :preview string
                            :on-click (fn [e]
                                        (router/navigate-page title e))}]))))])]))


(defn search-results-el
  [{:keys [results query index on-hover]}]
  [:> VStack {:align "stretch"
              :borderTopWidth "1px"
              :borderTopStyle "solid"
              :borderColor "separator.divider"
              :gap 1
              :p 4
              :overflowY "auto"
              :css {"@supports (overflow-y: overlay)" {:overflowY "overlay"}}
              :_empty {:display "none"}}
   (doall
     (for [[i x] (map-indexed list results)
           :let  [parent          (:block/parent x)
                  type            (if parent :block :node)
                  title           (or (:node/title parent) (:node/title x) (:block/string parent))
                  uid             (or (:block/uid parent) (:block/uid x))
                  navigate-to-uid (or (:block-search/navigate-uid x)
                                      (:block/uid x))
                  string          (:block/string x)]]
       (if (nil? x)
         ^{:key i}
         [result-el {:key      i
                     :title    query
                     :prefix   "Create page"
                     :preview  nil
                     :type     :page
                     :query    nil
                     :icon     (r/as-element [:> PageAddIcon])
                     :active?  (= i index)
                     :on-hover #(on-hover i)
                     :on-click (fn [_e]
                                 (let [block-uid (utils/gen-block-uid)]
                                   (dispatch [:athena/toggle])
                                   (dispatch [:page/new {:title     query
                                                         :block-uid block-uid
                                                         :source    :athena}])))}]
         [result-el {:key i
                     :title title
                     :query query
                     :type type
                     :icon (when (= i index) (r/as-element [:> ArrowRightIcon]))
                     :preview string
                     :active? (= i index)
                     :on-hover #(on-hover i)
                     :on-click (fn [e]
                                 (let [selected-page {:node/title   title
                                                      :block/uid    uid
                                                      :block/string string
                                                      :query        query}]
                                   (dispatch [:athena/toggle])
                                   (dispatch [:athena/update-recent-items selected-page])
                                   (if parent
                                     (router/navigate-uid navigate-to-uid)
                                     (router/navigate-page title e))))}])))])


(defn athena-component
  []
  (let [athena-open?         (subscribe [:athena/open])
        state                (r/atom {:index   0
                                      :query   nil
                                      :results []})
        search-handler       (create-search-handler state)]
    (fn []
      ;; v3's Modal -> Dialog rename: isOpen/onClose -> open/onOpenChange, closeOnEsc ->
      ;; closeOnEscape. Dialog.Root renders no DOM itself, so the style props Modal used to take
      ;; directly (maxHeight/display/outline) move onto Dialog.Content, the actual visible
      ;; surface.
      [:<>
       [:> BackCloses {:open    (boolean @athena-open?)
                       :onClose #(dispatch [:athena/toggle])}]
       [:> (.-Root Dialog) {:scrollBehavior "inside"
                            :size           "md"
                            :motionPreset   "none"
                            :closeOnEscape  true
                            :initialFocusEl #(getElement "athena-input")
                            :open           @athena-open?
                            :onOpenChange   (fn [details]
                                              (when-not (.-open details)
                                                (dispatch [:athena/toggle])))}
        [:> (.-Backdrop Dialog)]
        [:> (.-Positioner Dialog)
         [:> (.-Content Dialog) {:aria-label "Find or create a page"
                                 :minHeight {:base "var(--screen-height)" :md "auto"}
                                 :maxHeight {:base "var(--screen-height)" :md "60vh"}
                                 ;; The full screen dialog reaches the edges.
                                 :my {:mdDown 0}
                                 :borderRadius {:mdDown 0}
                                 :pt {:base "var(--safe-area-inset-top)" :md 0}
                                 :pr {:base "var(--safe-area-inset-right)" :md 0}
                                 :pb {:base "var(--safe-area-inset-bottom)" :md 0}
                                 :pl {:base "var(--safe-area-inset-left)" :md 0}
                                 :display "flex"
                                 :outline "none"
                                 :width {:base "100%" :md "45rem"}
                                 :class "athena-modal"
                                 :overflow "hidden"
                                 :backdropFilter "blur(20px)"
                                 :bg "background.vibrancy"
                                 :maxWidth {:base "100vw" :md "calc(100vw - 4rem)"}}
          ;; From md up a click beside the dialog closes it; a full screen has no
          ;; beside.
          [:> CloseButton {:aria-label "Close search"
                           :display {:base "inline-flex" :md "none"}
                           :position "absolute"
                           :zIndex 1
                           :top "calc(var(--safe-area-inset-top) + 1.75rem)"
                           :right "calc(var(--safe-area-inset-right) + 0.5rem)"
                           :onClick #(dispatch [:athena/toggle])}]
          [:> Input
           {:type "search"
            :inputMode "search"
            :enterKeyHint "search"
            :autoCapitalize "off"
            :autoComplete "off"
            :width "100%"
            :border 0
            :fontSize "4xl"
            :fontWeight "300"
            :lineHeight "1.3"
            :letterSpacing "-0.03em"
            :color "inherit"
            :background "none"
            :borderRadius 0
            :height "auto"
            :padding {:base "1.5rem 7rem 1.5rem 1.5rem" :md "1.5rem 4rem 1.5rem 1.5rem"}
            :cursor "text"
            :id "athena-input"
            :required true
            :_focus {:outline "none"}
            :css {"::placeholder" {:color "foreground.secondary"}
                  "::-webkit-search-cancel-button" {:display "none"}}
            :placeholder "Find or Create Page"
            :on-change   (fn [e] (search-handler (.. e -target -value)))
            :on-key-down (fn [e] (key-down-handler e state))}]
          (when (:query @state)
            [:> IconButton {:aria-label "Clear search"
                            :background "none"
                            :color "foreground.secondary"
                            :position "absolute"
                            :transition "opacity 0.1s ease, background 0.1s ease"
                            :cursor "pointer"
                            :border 0
                            :right {:base "4rem" :md "2rem"}
                            :placeItems "center"
                            :placeContent "center"
                            :height "2.5rem"
                            :width "2.5rem"
                            :borderRadius "full"
                            :display "flex"
                            :top {:base "calc(var(--safe-area-inset-top) + 1.75rem)" :md "2rem"}
                            :onClick (fn []
                                       (search-handler "")
                                       (doto (getElement "athena-input")
                                         (-> .-value (set! ""))
                                         (.focus)))}
             [:> XmarkIcon {:boxSize 6}]])
          [results-el state]
          [search-results-el (assoc @state :on-hover #(swap! state assoc :index %))]]]]])))
