^:cljstyle/ignore
(ns ^{:doc
      "
      Graph and controls are designed to work with local and global graph
      global graphs vs local graphs -- local graphs have an explicit root node
      and customizations are based on that where as global doesn't have an explicit root"}
 athens.views.pages.graph
  (:require
   ["/components/Icons/Icons" :refer [ChevronDownIcon]]
   ["/components/utils/SimpleSwitch" :refer [SimpleSwitch]]
   ["@chakra-ui/react" :refer [Box Flex VStack HStack Field Input CollapsibleRoot CollapsibleTrigger CollapsibleContent]]
   ["react-force-graph-2d$default" :as ForceGraph2D]
   [athens.db :as db]
   [athens.lib.dates.core :as dates]
   [athens.router :as router]
   [clojure.set :as set]
   [datascript.core :as d]
   [re-frame.core :as rf :refer [subscribe]]
   [re-frame.db :as rf-db]
   [reagent.core :as r]))


(defn- css-color
  "Resolved value of a Chakra color token (a CSS custom property). The graph
  draws to a canvas, which cannot use var(), so it reads the computed value."
  [token fallback]
  (let [v (-> (js/getComputedStyle js/document.documentElement)
              (.getPropertyValue (str "--chakra-colors-" token))
              .trim)]
    (if (seq v) v fallback)))


(defn- graph-theme
  "Canvas colours from the semantic tokens, so the graph follows the palette
  in both themes. Fallbacks apply only before the theme stylesheet exists."
  [dark?]
  {:graph-node-normal (css-color "foreground-secondary" (if dark? "hsla(0, 0%, 100%, 0.57)" "#909090"))
   :graph-node-hlt    (css-color "brand" "#0071DB")
   :graph-link-normal (css-color "separator-divider" (if dark? "#ffffff11" "#cfcfcf"))})


;; -------------------------------------------------------------------
;; --- re-frame stuff ---
;; --- read comments at top of file for more ---


(defn graph-conf-value
  [db]
  (-> db :athens/persist :graph-conf))


(rf/reg-sub
  :graph/conf
  (fn [db _]
    (graph-conf-value db)))


(rf/reg-event-fx
  :graph/set-conf
  (fn [{:keys [db]} [_ k v]]
    {:db (update-in db [:athens/persist :graph-conf] #(assoc % k v))}))


;; -------------------------------------------------------------------
;; --- graph data ---


(defn build-nodes
  "Every page, sized by how many blocks link to it."
  []
  (let [ref-counts (into {} (d/q '[:find ?e (count ?r)
                                   :where
                                   [?r :block/refs ?e]]
                                 @db/dsdb))]
    (map (fn [[e u t]]
           {"id"    e
            "uid"   u
            "label" t
            "val"   (get ref-counts e 1)})
         (d/q '[:find ?e ?u ?t
                :where
                [?e :node/title ?t]
                [?e :block/uid ?u]]
              @db/dsdb))))


(defn build-links
  []
  (->> (d/q '[:find ?e ?u ?r
              :where
              [?e :node/title ?t]
              [?e :block/uid ?u]
              [?r :block/refs ?e]]
            @db/dsdb)
       (map (fn [[node-eid node-uid ref]]
              (let [first-parent (-> ref
                                     db/get-parents-recursively
                                     first)]
                {"source"     (:db/id first-parent)
                 "source-uid" node-uid
                 "target"     node-eid
                 "target-uid" (:block/uid first-parent)})))
       (remove (fn [x]
                 (or (= (get x "source") nil)
                     (= (get x "target") nil))))))


(defn linked-nodes
  [all-links node-id]
  (->> all-links
       (map (fn [link]
              (cond
                (= (get link "source") node-id)
                (get link "target")

                (= (get link "target") node-id)
                (get link "source")

                :else nil)))
       (remove nil?)
       set))


(defn n-level-linked
  "Nodes that are n levels away from current node"
  [all-links node-id levels]
  (loop [cur-nodes #{node-id}
         levels    levels]
    (if (= levels 0)
      cur-nodes
      (recur (apply set/union cur-nodes (mapv #(linked-nodes all-links %) cur-nodes))
             (- levels 1)))))


;; -------------------------------------------------------------------
;; --- comps ---


(defn graph-control-section
  "A single collapsible section of graph-controls. Built on Collapsible.Root/Trigger/Content
  rather than Chakra v3's Accordion - not because Accordion itself was at fault (isolated via
  Playwright interaction testing: this page throws a continuous React 'Maximum update depth
  exceeded' loop from graph-root/ForceGraph2D alone, with graph-controls removed entirely from
  the tree - a pre-existing bug unrelated to this migration, see MODERNIZATION_LEARNINGS.md's
  Phase G entry), but because Collapsible (already proven stable elsewhere, e.g. Widget.tsx's
  sidebar widgets) gives the same independently-togglable-sections UX with a smaller, already-
  verified API surface."
  [_title & _children]
  (let [open? (r/atom false)]
    (fn [title & children]
      [:> Box {:borderTop "1px solid" :borderColor "separator.divider"}
       [:> CollapsibleRoot {:open @open?
                            :onOpenChange (fn [details] (reset! open? (.-open details)))}
        [:> CollapsibleTrigger {:width "full"
                                :layerStyle "touchTarget"
                                :borderRadius "sm"
                                :px 3
                                :py 2
                                :cursor "pointer"
                                :fontWeight "medium"}
         [:> HStack {:justify "space-between" :width "full"}
          [:span title]
          ;; v3's Icon recipe has no default size (unlike v2's implicit 1em) - a bare icon with
          ;; nothing else constraining it can render at an arbitrary size, forcing this whole
          ;; panel wider than its nominal 14em and off the right edge of the viewport. Same root
          ;; cause as the Daily Note overline icon and Widget toggle chevrons - see
          ;; MODERNIZATION_LEARNINGS.md's "bare icon sizing" entry.
          [:> ChevronDownIcon {:width "1em"
                               :height "1em"
                               :style {:transform (if @open? "rotate(180deg)" "rotate(0deg)")
                                       :transition "transform 0.2s"}}]]]
        [:> CollapsibleContent
         (into [:> VStack {:align "stretch" :p 3}] children)]]])))


(defn- number-setting
  "A setting that is a whole number from `min` to `max`. Anything else that is
  typed is not saved, and leaving the field shows the saved number again."
  [{:keys [label setting min max]} input-props]
  (let [saved #(get (graph-conf-value @rf-db/app-db) setting)]
    [:> (.-Root Field)
     [:> (.-Label Field) label]
     [:> Input (merge {:type         "number"
                       :enterKeyHint "done"
                       :min          min
                       :max          max
                       :defaultValue (saved)
                       :onChange     (fn [e]
                                       (let [n (.. e -target -valueAsNumber)]
                                         (when (and (js/Number.isInteger n) (<= min n max))
                                           (rf/dispatch [:graph/set-conf setting n]))))
                       :onBlur       (fn [e] (set! (.. e -target -value) (saved)))}
                      input-props)]]))


(defn graph-controls
  [local-node-eid]
  (fn []
    (let [graph-conf @(subscribe [:graph/conf])]
      ;; Below md the panel would cover much of the canvas, so it follows the
      ;; canvas instead of lying on it.
      [:> VStack {:width {:base "auto" :md "14em"}
                  :position {:base "static" :md "absolute"}
                  :flexShrink 0
                  :maxHeight {:base "50%" :md "none"}
                  :overflow {:base "auto" :md "hidden"}
                  :bg "background.basement"
                  :borderRadius "md"
                  :align "stretch"
                  :gap 0
                  ;; The page-wide graph's panel sits at the screen's bottom
                  ;; edge; a local graph's sits inside its card.
                  :bottom (if local-node-eid 2 "calc(0.5rem + var(--safe-area-inset-bottom))")
                  :right 2
                  :data-testid "graph-controls"}
       (when-not local-node-eid
         [graph-control-section "Nodes"
          [number-setting
           {:label "Highlighted link levels" :setting :hlt-link-levels :min 1 :max 5}
           {:inputMode "numeric"}]
          [:> SimpleSwitch {:isChecked (:orphans? graph-conf)
                            :onChange #(rf/dispatch [:graph/set-conf :orphans? %])}
           "Orphan nodes"]
          [:> SimpleSwitch {:isChecked (:daily-notes? graph-conf)
                            :onChange #(rf/dispatch [:graph/set-conf :daily-notes? %])}
           "Daily notes"]])
       [graph-control-section "Forces"
        [number-setting
         {:label "Link distance" :setting :link-distance :min 5 :max 95}
         {:inputMode "numeric" :step 5}]
        [number-setting
         ;; No :inputMode: it only takes negative values, and a numeric keypad
         ;; may have no minus key.
         {:label "Attraction force" :setting :charge-strength :min -30 :max 0}
         {:step 5}]]
       (when local-node-eid
         [graph-control-section "Local options"
          [number-setting
           {:label "Local depth" :setting :local-depth :min 1 :max 5}
           {:inputMode "numeric"}]
          [:> SimpleSwitch {:isChecked (:root-links-only? graph-conf)
                            :onChange (fn [checked?]
                                        (rf/dispatch [:graph/set-conf :root-links-only? checked?]))}
           "Only root links?"]])])))


(def ^:private no-focus
  {:selected nil :linked #{}})


;; Half of the 44px a touch target measures, in screen pixels.
(def ^:private finger-radius 22)


(defn- node-radius
  "Returns the drawn radius of a node in graph units."
  [^js node global-scale]
  (max 1.3 (* 3 (/ (js/Math.sqrt (.-val node)) global-scale))))


(defn- draw-circle
  [^js ctx ^js node radius]
  (.beginPath ctx)
  (.arc ctx (.-x node) (.-y node) radius 0 (* js/Math.PI 2))
  (.fill ctx))


(defn- draw-node
  "Draws a node, with its title when zoomed in or selected."
  [theme local-node-eid {:keys [selected linked]} ^js node ^js ctx global-scale]
  (let [node-id      (.-id node)
        selected?    (= selected node-id)
        highlighted? (and (not local-node-eid) (contains? linked node-id))
        radius       (node-radius node global-scale)
        font-size    (/ 10 global-scale)]
    (set! (.-fillStyle ctx)
          (if (or selected? highlighted? (= local-node-eid node-id))
            (:graph-node-hlt theme)
            (:graph-node-normal theme)))
    (when (or selected? (> global-scale 1.75))
      (set! (.-font ctx) (str (when (or selected? highlighted?) "bold ")
                              font-size "px IBM Plex Sans, Sans-Serif"))
      (let [label (.-label node)]
        (.fillText ctx label
                   (- (.-x node) (/ (.. ctx (measureText label) -width) 2))
                   (+ (.-y node) radius font-size))))
    (draw-circle ctx node radius)))


(defn- paint-finger-area
  "Paints where a tap picks up a node: at least a finger wide at any zoom."
  [^js node color ^js ctx global-scale]
  (set! (.-fillStyle ctx) color)
  (draw-circle ctx node (max (node-radius node global-scale)
                             (/ finger-radius global-scale))))


(defn- force-graph
  "The force graph at the size of its container. Only this re-renders when the
  size or the focus changes, so `:graphData` stays the same object: the library
  restarts the layout for a new one. A new `:nodeCanvasObject` makes it repaint."
  [size focus props draw]
  (let [current @focus]
    [:> ForceGraph2D (merge props
                            @size
                            {:nodeCanvasObject (fn [node ctx global-scale]
                                                 (draw current node ctx global-scale))})]))


(defn graph-root
  "Main graph-root where react-force-graph comp is rendered. It fills its
   positioned parent and follows that parent's size.
   Flow:
    build-links -> find nodes based on conf or build all nodes(local, daily and orphan node filter)
    further filter down links based on nodes(cleaning up)"
  [_local-node-eid]
  (let [focus           (r/atom no-focus)
        size            (r/atom {})
        wrapper-node    (atom nil)
        resize-observer (atom nil)
        graph           (atom nil)
        set-graph!      #(reset! graph %)
        apply-forces!   (fn []
                          (when-let [^js graph @graph]
                            ;; A plain deref: a lifecycle hook is not a reactive context.
                            (let [{:keys [charge-strength link-distance]} (graph-conf-value @rf-db/app-db)]
                              (.strength (.d3Force graph "charge") charge-strength)
                              (.distance (.d3Force graph "link") link-distance)
                              (.d3ReheatSimulation graph))))
        follow-size!    (fn []
                          (let [node   @wrapper-node
                                width  (.-clientWidth node)
                                height (.-clientHeight node)]
                            ;; A hidden container measures zero, and a canvas
                            ;; of no size cannot be read.
                            (when (and (pos? width) (pos? height))
                              (reset! size {:width width :height height})
                              (some-> ^js @graph
                                      (.d3Force "charge")
                                      (.distanceMax (/ (min width height) 2))))))]
    (r/create-class
      {:component-did-mount
       (fn [_this]
         ;; The observer also reports the size it starts with.
         (reset! resize-observer (js/ResizeObserver. follow-size!))
         (.observe ^js @resize-observer @wrapper-node)
         (apply-forces!))

       ;; Any setting that changed has made new `:graphData`, which starts the
       ;; layout again.
       :component-did-update
       (fn [_this _old-argv]
         (apply-forces!))

       :component-will-unmount
       (fn [_this]
         (.disconnect ^js @resize-observer))

       :reagent-render
       (fn [local-node-eid]
         (let [dark?                            @(subscribe [:theme/dark])
               coarse?                          @(subscribe [:madlibs.pointer/coarse?])
               graph-conf                       @(subscribe [:graph/conf])
               all-links                        (build-links)
               all-nodes-with-links             (->> all-links (mapcat #(vals %)) set)
               linked-nodes-without-daily-notes (->> all-links
                                                     (remove (fn [link]
                                                               (or (dates/is-daily-note (get link "source-uid"))
                                                                   (dates/is-daily-note (get link "target-uid")))))
                                                     (mapcat #(vals %))
                                                     set)
               nodes                            (cond->> (if local-node-eid
                                                           (let [near? (n-level-linked all-links local-node-eid (:local-depth graph-conf))]
                                                             (->> (build-nodes)
                                                                  (filter #(near? (get % "id")))
                                                                  (map #(assoc % "val" (if (= local-node-eid (get % "id")) 8 1)))))
                                                           (build-nodes))

                                                  (not (:daily-notes? graph-conf))
                                                  (remove (fn [node]
                                                            (dates/is-daily-note (get node "uid"))))

                                                  (not (:orphans? graph-conf))
                                                  (filter (fn [node]
                                                            (or (= local-node-eid (get node "id"))
                                                                (contains? all-nodes-with-links (get node "id")))))

                                                  (and (not (:daily-notes? graph-conf))
                                                       (not (:orphans? graph-conf)))
                                                  (filter (fn [node]
                                                            (contains? linked-nodes-without-daily-notes (get node "id")))))

               filtered-nodes-set               (->> nodes (map #(get % "id")) set)

               links                            (cond->> all-links

                                                  (or local-node-eid
                                                      (not (:daily-notes? graph-conf))
                                                      (not (:orphans? graph-conf)))
                                                  (filter (fn [link-obj]
                                                            (and (contains? filtered-nodes-set (get link-obj "source"))
                                                                 (contains? filtered-nodes-set (get link-obj "target")))))

                                                  (and local-node-eid
                                                       (:root-links-only? graph-conf)
                                                       (= (:local-depth graph-conf) 1))
                                                  (filter (fn [link-obj]
                                                            (or (= (get link-obj "source") local-node-eid)
                                                                (= (get link-obj "target") local-node-eid))))

                                                  true
                                                  (filter (fn [link-obj]
                                                            (or (contains? filtered-nodes-set (get link-obj "source"))
                                                                (contains? filtered-nodes-set (get link-obj "target"))))))

               theme                            (graph-theme dark?)
               linked-to                        (fn [^js node]
                                                  ;; Read at the time of the event, which is
                                                  ;; outside any render.
                                                  (n-level-linked all-links (.-id node)
                                                                  (:hlt-link-levels (graph-conf-value @rf-db/app-db))))
               open                             (fn [^js node ^js event]
                                                  (router/navigate-page (.-label node) event))
               props                            {:graphData (clj->js {:nodes nodes
                                                                      :links links})
                                                 :ref       set-graph!
                                                 :linkColor (fn [] (:graph-link-normal theme))}
               ;; A finger cannot hover: the first tap on a node selects it and
               ;; the second opens it. A finger that drags pans, so nodes stay put.
               input                            (if coarse?
                                                  {:enableNodeDrag       false
                                                   :nodePointerAreaPaint paint-finger-area
                                                   :onNodeClick          (fn [^js node event]
                                                                           (if (= (.-id node) (:selected @focus))
                                                                             (open node event)
                                                                             (reset! focus {:selected (.-id node)
                                                                                            :linked   (linked-to node)})))
                                                   :onBackgroundClick    #(reset! focus no-focus)}
                                                  {:onNodeClick open
                                                   :onNodeHover (fn [node]
                                                                  (let [linked (if node (linked-to node) #{})]
                                                                    (when-not (= linked (:linked @focus))
                                                                      (reset! focus {:selected nil :linked linked}))))})]
           [:div {:ref   #(reset! wrapper-node %)
                  :style {:position "absolute" :inset 0 :overflow "hidden"}}
            [force-graph size focus (merge props input)
             (partial draw-node theme local-node-eid)]]))})))


(defn page
  "The graph of the whole database, or the local graph around one page. Returns
  nil for a uid that no page has.
  Keep in mind block-uid -> db/id (more convenient)"
  ([]
   [:> Flex {:class     "graph-page"
             :direction "column"
             :flex      1
             :alignSelf "stretch"
             :minHeight 0}
    [:> Box {:position "relative"
             :flex     1
             :minHeight 0}
     [graph-root nil]]
    [graph-controls nil]])
  ([block-uid]
   (when-let [local-node-eid (->> [:block/uid block-uid] (d/pull @db/dsdb '[:db/id])
                                  :db/id)]
     [:<>
      [:> Box {:class        "graph-page"
               :alignSelf    "stretch"
               :justifySelf  "stretch"
               :overflow     "hidden"
               :height       "20em"
               :borderRadius "lg"
               :bg           "background.basement"
               :position     "relative"}
       [graph-root local-node-eid]]
      [graph-controls local-node-eid]])))
