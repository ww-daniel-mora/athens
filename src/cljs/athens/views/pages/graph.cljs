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
   ["@chakra-ui/react" :refer [Box VStack HStack Field Input CollapsibleRoot CollapsibleTrigger CollapsibleContent]]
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


;; all graph refs(react refs) reside in this atom
;; saving this to re-frame db is not ideal because of serialization
;; and objects losing their refs
(def graph-ref-map (r/atom {}))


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


(rf/reg-sub
  :graph/ref
  (fn [db [_ key]]
    (get-in db [:graph-ref key])))


(rf/reg-event-db
  :graph/set-graph-ref
  (fn [db [_ key val]]
    (assoc-in db [:graph-ref key] val)))


;; -------------------------------------------------------------------
;; --- graph data ---


(defn build-nodes
  []
  (let [all-nodes          (d/q '[:find [?e ...]
                                  :where
                                  [?e :node/title _]]
                                @db/dsdb)
        nodes-with-refs    (d/q '[:find [?e ...]
                                  :where
                                  [?e :node/title _]
                                  [_ :block/refs ?e]]
                                @db/dsdb)
        nodes-without-refs (set/difference (set all-nodes) (set nodes-with-refs))
        nodes-with-refs    (d/q '[:find ?e ?u ?t (count ?r)
                                  :in $ [?e ...]
                                  :where
                                  [?e :node/title ?t]
                                  [?e :block/uid ?u]
                                  [?r :block/refs ?e]]
                                @db/dsdb nodes-with-refs)
        nodes-without-refs (d/q '[:find ?e ?u ?t ?c
                                  :in $ [?e ...]
                                  :where
                                  [?e :node/title ?t]
                                  [?e :block/uid ?u]
                                  [(get-else $ ?e :always-nil-value 1) ?c]]
                                @db/dsdb nodes-without-refs)
        all-nodes          (map (fn [[e u t val]]
                                  {"id"    e
                                   "uid"   u
                                   "label" t
                                   "val"   val})
                                (concat nodes-with-refs nodes-without-refs))]
    all-nodes))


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


(defn graph-controls
  [local-node-eid]
  (fn []
    (let [graph-conf     @(subscribe [:graph/conf])
          graph-ref      (get @graph-ref-map (or local-node-eid :global))]
      [:> VStack {:width "14em"
                  :position "absolute"
                  :bg "background.basement"
                  :overflow "hidden"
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
          [:> (.-Root Field)
           [:> (.-Label Field) "Highlighted link levels"]
           [:> Input {:type "number"
                      :enterKeyHint "done"
                      :inputMode "numeric"
                      :value (or (:hlt-link-levels graph-conf) 1)
                      :min 1
                      :max 5
                      :step 1
                      :onChange (fn [e] (rf/dispatch [:graph/set-conf :hlt-link-levels (.. e -target -value)]))}]]
          [:> SimpleSwitch {:isChecked (:orphans? graph-conf)
                            :onChange (fn [checked?]
                                        (rf/dispatch [:graph/set-conf :orphans? checked?])
                                        (.d3ReheatSimulation graph-ref))}
           "Orphan nodes"]
          [:> SimpleSwitch {:isChecked (:daily-notes? graph-conf)
                            :onChange (fn [checked?]
                                        (rf/dispatch [:graph/set-conf :daily-notes? checked?])
                                        (.d3ReheatSimulation graph-ref))}
           "Daily notes"]])
       [graph-control-section "Forces"
        [:> (.-Root Field)
         [:> (.-Label Field) "Link distance"]
         [:> Input {:type "number"
                    :enterKeyHint "done"
                    :inputMode "numeric"
                    :value (:link-distance graph-conf)
                    :min 5
                    :max 95
                    :step 10
                    :onChange (fn [e]
                                ((and graph-ref (.. graph-ref (d3Force "link") (distance (.. e -target -value)))))
                                (.d3ReheatSimulation graph-ref))}]]
        [:> (.-Root Field)
         [:> (.-Label Field) "Attraction force"]
         [:> Input {:type "number"
                    :enterKeyHint "done"
                    ;; No :inputMode: it only takes negative values, and a
                    ;; numeric keypad may have no minus key.
                    :value (:charge-strength graph-conf)
                    :min -30
                    :max 0
                    :step 5
                    :onChange (fn [e]
                                ((and graph-ref (.. graph-ref (d3Force "charge") (distance (.. e -target -value)))))
                                (.d3ReheatSimulation graph-ref))}]]]
       (when local-node-eid
         [graph-control-section "Local options"
          [:> (.-Root Field)
           [:> (.-Label Field) "Local depth"]
           [:> Input {:type "number"
                      :enterKeyHint "done"
                      :inputMode "numeric"
                      :value (:local-depth graph-conf)
                      :min 1
                      :max 5
                      :step 1
                      :onChange (fn [e] (rf/dispatch [:graph/set-conf :local-depth (.. e -target -value)]))}]]
          [:> SimpleSwitch {:isChecked (:root-links-only? graph-conf)
                            :onChange (fn [checked?]
                                        (rf/dispatch [:graph/set-conf :root-links-only? checked?]))}
           "Only root links?"]])])))

;; Android's long press.
(def ^:private hold-ms 500)


(defn- held-touch?
  "Whether the pointer that went down with `down` and up with `up` was a finger
  held still."
  [^js down ^js up]
  (and (= "touch" (.-pointerType down))
       (< hold-ms (- (.-timeStamp up) (.-timeStamp down)))))


(defn graph-root
  "Main graph-root where react-force-graph comp is rendered
   Flow:
    build-links -> find nodes based on conf or build all nodes(local, daily and orphan node filter)
    further filter down links based on nodes(cleaning up)"
  ([] [graph-root nil])
  ([local-node-eid]
   (let [;; Hover highlighting belongs to the imperative canvas renderer. A
         ;; reactive atom made every mouse movement re-render this Reagent
         ;; component, replacing :graphData while ForceGraph was mutating it
         ;; and feeding React 19's update-depth loop. The graph's animation
         ;; loop already repaints the canvas, so a plain atom is sufficient.
         highlight-nodes (atom #{})
         dimensions      (r/atom {})
         ;; reagent.dom/dom-node (a wrapper around React's own findDOMNode) is
         ;; removed in Reagent 2.0/React 19 along with findDOMNode itself - a
         ;; :ref callback on our own wrapping div is the React 19-native
         ;; replacement for "give me the rendered DOM node of this component."
         wrapper-node    (atom nil)
         ;; Defined once per component instance (not inline in :reagent-render, which would
         ;; create a brand new closure - and therefore a new :ref identity - on every render).
         ;; React re-invokes a :ref callback whenever its identity changes even if the
         ;; underlying instance hasn't, so an inline lambda here swaps graph-ref-map (a reactive
         ;; r/atom graph-controls derefs) on every single render - a real, independent
         ;; correctness fix kept regardless, though isolated testing found it does NOT explain
         ;; this page's separate, pre-existing 'Maximum update depth exceeded' loop (that one
         ;; reproduces from graph-root/ForceGraph2D alone - see MODERNIZATION_LEARNINGS.md's
         ;; Phase G entry, not fixed here as out of this migration's scope).
         force-graph-ref (fn [el] (swap! graph-ref-map assoc (or local-node-eid :global) el))]
     (r/create-class
       {:component-did-mount
        (fn [_this]
          (let [dom-node   @wrapper-node
                ;; The global graph (no local-node-eid) needs the actual
                ;; sidebar-aware content area's own size - #app's parent is
                ;; the full window (sidebar included), which sized the
                ;; canvas ~150px wider than the space actually available
                ;; next to the sidebar, overflowing the viewport. .graph-page
                ;; (a local, embedded graph within a page) already sits
                ;; inside a correctly-sized card, so its parent is still the
                ;; right measurement there - only the global case changes.
                measured   (if local-node-eid
                             (.. dom-node (closest ".graph-page") -parentNode)
                             (.. dom-node (closest ".main-content")))
                ;; A plain, one-off deref, not rf/subscribe -
                ;; :component-did-mount is a React lifecycle hook, not a
                ;; Reagent render pass and not re-invoked per render, so
                ;; there's no reaction for subscribe to attach to. See
                ;; athens.views.blocks.textarea-keydown/textarea-key-down's
                ;; own docstring for the full reasoning (first fixed
                ;; there).
                graph-conf (graph-conf-value @rf-db/app-db)
                graph-ref  (get @graph-ref-map (or local-node-eid :global))]
            ;; Publish the measured size in a single reactive update. Two
            ;; successive swaps sent two distinct graphData objects through
            ;; the force-graph React wrapper during mount.
            (reset! dimensions
                    (if local-node-eid
                      {:width  (.-clientWidth measured)
                       :height (.-clientHeight measured)}
                      ;; Without .main-content's padding (safe areas, comments
                      ;; rail), or the canvas would make the page scroll by
                      ;; that much.
                      (let [style (js/getComputedStyle measured)
                            px    #(js/parseFloat (aget style %))]
                        {:width  (- (.-clientWidth measured) (px "paddingLeft") (px "paddingRight"))
                         :height (- (.-clientHeight measured) (px "paddingTop") (px "paddingBottom"))})))
            ;; set init forces for graph
            (when graph-ref
              (.. (.. graph-ref (d3Force "charge"))
                  (distanceMax (/ (min (:width @dimensions)
                                       (:height @dimensions))
                                  2)))
              (let [c-force (.. graph-ref (d3Force "center"))]
                (c-force (/ (:width @dimensions) 2) (/ (:height @dimensions) 2)))

              (.. (.. graph-ref (d3Force "charge")) (strength (:charge-strength graph-conf)))
              (.. (.. graph-ref (d3Force "link")) (distance (:link-distance graph-conf)))
              (.d3ReheatSimulation graph-ref))))

        :component-will-unmount
        (fn [_this]
          (swap! graph-ref-map assoc (or local-node-eid :global) nil))

        :reagent-render
        (fn [local-node-eid]
          (let [dark?                            @(subscribe [:theme/dark])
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
                                                            (->> (n-level-linked all-links local-node-eid (:local-depth graph-conf))
                                                                 (d/q '[:find ?e ?u ?t (count ?r)
                                                                        :in $ [?e ...]
                                                                        :where
                                                                        [?e :node/title ?t]
                                                                        [?e :block/uid ?u]
                                                                        [?r :block/refs ?e]]
                                                                      @db/dsdb)
                                                                 (map (fn [[e u t _val]]
                                                                        {"id"    e
                                                                         "uid"   u
                                                                         "label" t
                                                                         "val"   (if (= e local-node-eid) 8 1)}))
                                                                 (remove (fn [node-obj]
                                                                           (nil? (get node-obj "uid"))))
                                                                 doall)
                                                            (build-nodes))

                                                   (not (:daily-notes? graph-conf))
                                                   (remove (fn [node]
                                                             (dates/is-daily-note (get node "uid"))))

                                                   (not (:orphans? graph-conf))
                                                   (filter (fn [node]
                                                             (contains? all-nodes-with-links (get node "id"))))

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

                theme                            (graph-theme dark?)]
            [:div {:ref   #(reset! wrapper-node %)
                   :style {:width "100%" :height "100%"}}
             [:> ForceGraph2D
              {:graphData        {:nodes nodes
                                  :links links}
               ;; example data
               #_{:nodes [{"id" "foo", "name" "name1", "val" 1}
                        {"id" "bar", "name" "name2", "val" 10}]
                :links [{"source" "foo", "target" "bar"}]}
               :width            (:width  @dimensions)
               :height           (:height @dimensions)
               :ref              force-graph-ref
               ;; link
               :linkColor        (fn [] (:graph-link-normal theme))
               ;; node
               :nodeCanvasObject (fn [^js node ^js ctx global-scale]
                                   (let [label            (.. node -label)
                                         val              (.. node -val)
                                         node-id          (.. node -id)
                                         x                (.. node -x)
                                         y                (.. node -y)
                                         scale-factor     3
                                         font-size        (/ 10 global-scale)
                                         text-width       (.. ctx (measureText label) -width)
                                         radius           (max 1.3 (-> (js/Math.sqrt val)
                                                                       (/ global-scale)
                                                                       (* scale-factor)))
                                         highlighted?     (contains? @highlight-nodes node-id)
                                         local-root-node? (and local-node-eid node-id (= local-node-eid node-id))]

                                     ;; node color
                                     (set! (.-fillStyle ctx)
                                           (cond
                                             local-root-node? (:graph-node-hlt theme)
                                             (and highlighted? (not local-node-eid)) (:graph-node-hlt theme)
                                             :else (:graph-node-normal theme)))

                                     ;; text
                                     (when (> global-scale 1.75)
                                       (set! (.-font ctx) (str (when (and highlighted? (not local-node-eid))
                                                                 "bold ")
                                                               font-size "px IBM Plex Sans, Sans-Serif"))
                                       (.fillText ctx label
                                                  (- x (/ text-width 2))
                                                  (+ y radius font-size)))

                                     (.beginPath ctx)
                                     ;; https://developer.mozilla.org/en-US/docs/Web/API/CanvasRenderingContext2D/arc
                                     (.arc ctx x y radius 0 (* js/Math.PI 2))
                                     (.fill ctx)))
               ;; node actions
               :onNodeClick (fn [^js node ^js event ^js down]
                              ;; A finger held on a node only shows its
                              ;; links, which onNodeHover does.
                              (when-not (held-touch? down event)
                                (router/navigate-page (.. node -label) event)))
               :onNodeHover (fn [^js node]
                              ;; Plain deref, not rf/subscribe - this is a
                              ;; third-party (react-force-graph-2d) interop
                              ;; callback, fired on every canvas hover
                              ;; entirely outside Reagent's render cycle -
                              ;; see :component-did-mount above.
                              (let [graph-conf (graph-conf-value @rf-db/app-db)
                                    next-highlight
                                    (if-let [node-id (some-> node (.. -id))]
                                      (n-level-linked all-links node-id (:hlt-link-levels graph-conf))
                                      #{})]
                                (when-not (= next-highlight @highlight-nodes)
                                  (reset! highlight-nodes next-highlight))))}]]))}))))


(defn page
  "Designed to work with local or global graphs
   Keep in mind block-uid -> db/id (more convenient)"
  ([] [page nil])
  ([block-uid]
   (let [local-node-eid (when block-uid
                          (->> [:block/uid block-uid] (d/pull @db/dsdb '[:db/id])
                               :db/id))]
     [:<>
      [:> Box (if local-node-eid
                {:class "graph-page"
                 :alignSelf "stretch"
                 :justifySelf "stretch"
                 :overflow "hidden"
                 :height "20em"
                 :borderRadius "lg"
                 :bg "background.basement"
                 :position "relative"}
                {:class "graph-page"})
       [graph-root local-node-eid]]
      [graph-controls local-node-eid]])))
