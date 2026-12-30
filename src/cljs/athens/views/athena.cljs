(ns athens.views.athena
  (:require
    ["/components/Icons/Icons" :refer [PageAddIcon XmarkIcon ArrowRightIcon ChevronLeftIcon]]
    ["/components/Layout/BackCloses" :refer [BackCloses]]
    ["/components/utils/fullScreenDialog" :refer [fullScreenBelowMd]]
    ["@chakra-ui/react" :refer [Dialog VStack Button IconButton Input HStack Heading Text Box]]
    [athens.features.find.core :as find]
    [athens.features.graph.core :as graph]
    [athens.features.graphs.core :as graphs]
    [athens.features.pages.core :as pages]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.lib.logging.core :as log]
    [athens.lib.text.core :as text]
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
                 (text/split-on txt query))))


(def ^:private word-limit 20)
(def ^:private related-limit 10)


(defn related
  "The blocks that mean something close to the question and are not in the results. None
  until the search for words has answered, as its rows go above them."
  [{:keys [results words-found? like]}]
  (when words-found?
    (let [shown (into #{} (map :block/uid) results)]
      (into [] (comp (remove (comp shown :block/uid)) (take related-limit)) like))))


(defn- rows
  "All that can be chosen, from top to bottom."
  [state]
  (into (:results state) (related state)))


(defn listed
  "The rows that are there at once for `query`, of which Enter opens the first. nil is the
  row that creates the page. It is below the pages that match, so that a name typed by half
  opens the page and does not make another, and it is missing when the page exists."
  [query uid pages graphs]
  (-> (if uid [{:block/uid uid :node/title query}] [])
      (into pages)
      (into (when-not uid [nil]))
      (into graphs)))


(defn create-search-handler
  [state]
  (fn [query]
    (if (str/blank? query)
      (do (find/forget! ::search)
          (find/forget! ::related)
          (reset! state {:index   0
                         :query   nil
                         :results []}))
      ;; The names of all pages are here. The blocks come after them, so that a row
      ;; that is chosen already stays where it is.
      (do (reset! state {:index   0
                         :query   query
                         :results (listed query
                                          (graph/page-uid query)
                                          (graph/pages-matching query query)
                                          (graphs/matching query))})
          (find/blocks! ::search {:text query}
                        {:limit    word-limit
                         :on-found #(swap! state (fn [now] (-> now (update :results into %) (assoc :words-found? true))))})
          ;; As many more as the search for words can have found as well.
          (find/blocks-like! ::related query
                             {:limit    (+ related-limit word-limit)
                              :on-found #(swap! state assoc :like %)})))))


(defn key-down-handler
  [e state]
  (let [key                           (.. e -keyCode)
        shift?                        (.. e -shiftKey)
        {:keys [index query]}         @state
        results                       (rows @state)
        item                          (get results index)
        navigate-uid                  (or (:block/open item) (:block/uid item))]
    (cond
      (= KeyCodes.ENTER key) (cond
                               (and (nil? item) (str/blank? query))
                               nil

                               ;; if page doesn't exist, create and open
                               (nil? item)
                               (do (dispatch [:athena/close])
                                   (log/debug "athena key down" (pr-str {:title query}))
                                   (pages/create! query shift?))
                               ;; another graph
                               (:address item)
                               (do (dispatch [:athena/close])
                                   (graphs/open! (:address item)))
                               ;; if shift: open in right-sidebar
                               shift?
                               (do (dispatch [:athena/close])
                                   (let [title (:node/title item)]
                                     (right-sidebar/open-item! (if title
                                                                 [:page title]
                                                                 [:block navigate-uid]))))
                               ;; else open in main view
                               :else
                               (let [title (:node/title item)]
                                 (dispatch [:athena/close])
                                 (if title
                                   ;; The caret goes to its first block, when that is here.
                                   (router/navigate-page title)
                                   (do (router/navigate-uid navigate-uid)
                                       (dispatch [:editing/block-opened navigate-uid])))))

      (= key KeyCodes.UP)
      (do
        (.. e preventDefault)
        (swap! state update :index #(dec (if (zero? %) (count results) %)))
        (let [cur-index (:index @state)
              ;; Search input box
              input-el  (.. e -target)
              ;; Get the result list container which is the last element child
              ;; of the whole athena component.
              result-el (.. input-el (closest ".athena-modal") -lastElementChild)
              ;; Get next element in the result list
              next-el   (nth (array-seq (.querySelectorAll result-el "button")) cur-index)]
          ;; Check if next el is beyond the bounds of the result list and scroll if so
          (scroll-into-view next-el result-el (not= cur-index (dec (count results))))))

      (= key KeyCodes.DOWN)
      (do
        (.. e preventDefault)
        (swap! state update :index #(if (= % (dec (count results))) 0 (inc %)))
        (let [cur-index (:index @state)
              input-el  (.. e -target)
              result-el (.. input-el (closest ".athena-modal") -lastElementChild)
              next-el   (nth (array-seq (.querySelectorAll result-el "button")) cur-index)]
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
    [:> Heading {:as "h3"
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
    [:<> {}
     ;; Without a question and without recent pages there is no list to name.
     (when (or (not no-query?) (seq recent-items))
       [:> HStack {:flexShrink 0
                   :fontSize "sm"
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
         " to open in right sidebar."]])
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
                                        (dispatch [:athena/close])
                                        (router/navigate-page title e))}]))))])]))


(defn- result-rows
  "The rows of `results`, of which the first is number `from` in the whole list."
  [{:keys [query index on-hover]} from results]
  (doall
    (for [[i x] (map-indexed (fn [n x] [(+ from n) x]) results)
          :let  [page   (:block/page x)
                 type   (if page :block :node)
                 title  (:node/title (or page x))
                 uid    (:block/uid (or page x))
                 string (:block/string x)]]
      (cond
        (:address x)
        ^{:key i}
        [result-el {:title    (:name x)
                    :prefix   "Go to graph"
                    :query    query
                    :preview  (:people x)
                    :icon     (when (= i index) (r/as-element [:> ArrowRightIcon]))
                    :active?  (= i index)
                    :on-hover #(on-hover i)
                    :on-click (fn [_e]
                                (dispatch [:athena/close])
                                (graphs/open! (:address x)))}]

        (nil? x)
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
                                (dispatch [:athena/close])
                                (pages/create! query false))}]

        :else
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
                                  (dispatch [:athena/close])
                                  (dispatch [:athena/update-recent-items selected-page])
                                  (if page
                                    (router/navigate-uid (:block/open x))
                                    (router/navigate-page title e))))}]))))


(defn search-results-el
  [{:keys [results] :as state}]
  [:> VStack {:align "stretch"
              :borderTopWidth "1px"
              :borderTopStyle "solid"
              :borderColor "separator.divider"
              :gap 1
              :p 4
              :overflowY "auto"
              :css {"@supports (overflow-y: overlay)" {:overflowY "overlay"}}
              :_empty {:display "none"}}
   (result-rows state 0 results)
   (when-let [found (seq (related state))]
     [:> VStack {:align           "stretch"
                 :gap             1
                 :role            "group"
                 :aria-labelledby "athena-related"}
      [:> Heading {:id    "athena-related"
                   :size  "xs"
                   :color "foreground.secondary"
                   :px    3
                   :pt    3
                   :pb    1}
       "Related"]
      (result-rows state (count results) found)])])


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
                       :onClose #(dispatch [:athena/close])}]
       [:> (.-Root Dialog) {:scrollBehavior "inside"
                            :size           "md"
                            :motionPreset   "none"
                            :closeOnEscape  true
                            :initialFocusEl #(getElement "athena-input")
                            :open           @athena-open?
                            :onOpenChange   (fn [details]
                                              (when-not (.-open details)
                                                (dispatch [:athena/close])))}
        [:> (.-Backdrop Dialog)]
        [:> (.-Positioner Dialog)
         [:> (.-Content Dialog) (merge {:aria-label "Find or create a page"
                                        :display "flex"
                                        :outline "none"
                                        :width {:base "100%" :md "45rem"}
                                        :class "athena-modal"
                                        :overflow "hidden"
                                        :backdropFilter "blur(20px)"
                                        :bg "background.vibrancy"}
                                       (-> (js->clj fullScreenBelowMd :keywordize-keys true)
                                           (assoc-in [:maxWidth :md] "calc(100vw - 4rem)")
                                           (assoc-in [:maxHeight :md] "60vh")))
          ;; From md up a click beside the dialog closes it; a full screen has no
          ;; beside.
          [:> IconButton {:aria-label "Close search"
                          :variant "ghost"
                          :colorPalette "subtle"
                          :display {:base "inline-flex" :md "none"}
                          :position "absolute"
                          :zIndex 1
                          :top "calc(var(--safe-area-inset-top) + 1.25rem)"
                          :left "calc(var(--safe-area-inset-left) + 0.5rem)"
                          :onClick #(dispatch [:athena/close])}
           [:> ChevronLeftIcon {:boxSize 6}]]
          [:> Input
           {:type "search"
            :inputMode "search"
            :enterKeyHint "search"
            :autoCapitalize "off"
            :autoComplete "off"
            :width "100%"
            ;; A long list below takes nothing from this, so its rows stay where they are.
            :flexShrink 0
            :border 0
            :fontSize {:base "2xl" :md "4xl"}
            :fontWeight "300"
            :lineHeight "1.3"
            :letterSpacing "-0.03em"
            :color "inherit"
            :background "none"
            :borderRadius 0
            :height "auto"
            :padding {:base "1.5rem 4rem 1.5rem 3.5rem" :md "1.5rem 4rem 1.5rem 1.5rem"}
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
                            :right {:base "calc(var(--safe-area-inset-right) + 1rem)" :md "2rem"}
                            :placeItems "center"
                            :placeContent "center"
                            :height "2.5rem"
                            :width "2.5rem"
                            :borderRadius "full"
                            :display "flex"
                            :top {:base "calc(var(--safe-area-inset-top) + 1.25rem)" :md "2rem"}
                            :onClick (fn []
                                       (search-handler "")
                                       (doto (getElement "athena-input")
                                         (-> .-value (set! ""))
                                         (.focus)))}
             [:> XmarkIcon {:boxSize 6}]])
          [results-el state]
          [search-results-el (assoc @state :on-hover #(swap! state assoc :index %))]]]]])))
