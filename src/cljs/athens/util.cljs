(ns athens.util
  (:require
    ["/components/utils/toaster" :refer [toaster]]
    ["@chakra-ui/react" :refer [Toaster Toast CloseButton]]
    ["textarea-caret" :as getCaretCoordinates]
    [athens.config :as config]
    [athens.web-utils :as web-utils]
    [clojure.string :as string]
    [cognitect.transit :as tr]
    [com.rpl.specter :as s]
    [goog.dom :refer [getElement setProperties]]
    [re-frame.core :as rf]
    [reagent.core :as r])
  (:require-macros
    [com.rpl.specter :refer [recursive-path]])
  (:import
    (goog.events
      KeyCodes)))


;; Chakra v3 replaced createStandaloneToast() (a bundled {ToastContainer, toast} pair) with
;; createToaster (a standalone store, same "works outside/before the ChakraProvider tree"
;; property) + a separate <Toaster> component that renders it. ToastContainer here is that
;; renderable component, pre-bound to our toaster instance via a thin wrapper so call sites
;; (views.cljs's [:> ToastContainer]) don't need to change. toast/create-toast below is the
;; direct replacement for the old toast fn - same call shape (clj->js {:title ... :status ...}
;; -> {:title ... :type ...}, see below), just renamed at every call site since "status" isn't
;; a valid key in v3's toast Options (see @zag-js/toast's Options type - it's "type"). The
;; toaster store itself lives in components/utils/toaster.ts (not created here) so TSX
;; components (e.g. AppToolbar's own toasts) can share the same instance/renderer.
;;
;; Real, previously-undetected bug fixed here: <Toaster> is a render-prop component
;; (@ark-ui/react's toaster.js destructures `children` from props and calls it directly as
;; `children(ctx)` per toast, NOT normal React children reconciliation) - every single toast
;; in the app has thrown "TypeError: children is not a function" the moment it tried to
;; render, ever since the v2->v3 migration, since no `children` render fn was ever supplied
;; here. Never noticed because most `toast` call sites are fire-and-forget error handlers
;; (nothing else observes whether the toast itself rendered), and the copy-to-clipboard call
;; sites this always paired with independently threw first on any non-secure-context (plain
;; HTTP) deployment, in either case the caller and any surrounding UI kept working, so the
;; broken toast was silent. `children` here composes Toast.Root/.Indicator/.Title/
;; .CloseTrigger, matching the `toast` slotRecipe's own declared slots (theme.js -
;; `slots: ['root', 'title', 'indicator']`) and the CloseTrigger asChild convention already
;; used for Dialog elsewhere in this codebase.
;;
;; A second, previously-undetected bug fixed here: this render fn never composed
;; Toast.Description or Toast.ActionTrigger, even though every existing `toast` call site that
;; passes a :description (events.cljs's :undo/:redo/paste/upload failures, among others) relies
;; on it being shown - it was silently swallowed, never rendered, never thrown (unlike the
;; missing-children bug above, this one had no error to notice). Composing both here fixes every
;; existing caller at once, and is what notifications' own delivery.cljs (a toast with a "View"
;; action navigating to the trigger block) needs going forward - :action's onClick is wired
;; automatically by Ark's own toast machine from whatever {:label :onClick} map was passed at
;; creation (confirmed against @ark-ui/react's ToastActionTrigger source: it composes
;; useToastContext().getActionTriggerProps(), not a prop this component supplies), so nothing
;; here needs to know what a given toast's action actually does.
(defn ToastContainer
  []
  [:> Toaster {:toaster toaster}
   (fn [toast-ctx]
     (r/as-element
       [:> (.-Root Toast)
        [:> (.-Indicator Toast)]
        [:> (.-Title Toast) (.-title toast-ctx)]
        (when-let [description (.-description toast-ctx)]
          [:> (.-Description Toast) description])
        (when-let [action (.-action toast-ctx)]
          [:> (.-ActionTrigger Toast) (.-label action)])
        [:> (.-CloseTrigger Toast) {:asChild true}
         [:> CloseButton {:size "sm"}]]]))])


(defn toast
  "Same call shape as Chakra v2's toast fn: pass a clj->js map with :title/:description/etc.
  :status is renamed to :type here (v3's field name), so every existing call site (which all
  use :status, matching the old Chakra v2 API) keeps working unchanged."
  [opts]
  (let [status (.-status opts)]
    (when (some? status)
      (set! (.-type opts) status)
      (js-delete opts "status")))
  (.create toaster opts))


(defn dismiss-toast
  [id]
  (.dismiss toaster id))


(defn copy-to-clipboard!
  "navigator.clipboard requires a secure context (HTTPS or localhost) - it's
  entirely undefined otherwise, not just permission-denied. Athens is commonly
  served over plain HTTP on a bare LAN IP (this IS the self-hosted \"lan
  party\" use case this project is named for, not an edge case) - every
  `.. js/navigator -clipboard (writeText ...)` call in this codebase used to
  throw \"navigator.clipboard is undefined\" for exactly that common case.
  Falls back to the classic hidden-textarea + document.execCommand(\"copy\")
  trick, which works regardless of secure-context status - deprecated but
  still supported everywhere, and the standard workaround for this exact
  limitation."
  [text]
  (if (some-> js/navigator .-clipboard .-writeText)
    (.. js/navigator -clipboard (writeText text))
    (let [textarea (.createElement js/document "textarea")]
      (set! (.-value textarea) text)
      (set! (.. textarea -style -position) "fixed")
      (set! (.. textarea -style -opacity) "0")
      (.. js/document -body (appendChild textarea))
      (.focus textarea)
      (.select textarea)
      (try
        (.execCommand js/document "copy")
        (finally
          (.. js/document -body (removeChild textarea)))))))


;; embed block

(declare specter-recursive-path)


(defn embed-uid->original-uid
  "Return the original-uid for uid if it is embed, otherwise returns uid.
   Embeds have a modified and local uid to make them unique for selection and focus.
   But for presence, the original uid is used instead because the embed uid
   is not present in other clients."
  [uid]
  (-> uid (string/split #"-embed-") first))


(defn recursively-modify-block-for-embed
  "Modify the block and all the block children to have same embed-id for
   referencing the embed block rather than block in original page"
  [block embed-id]
  (s/transform
    (specter-recursive-path #(contains? % :block/uid))
    (fn [{:block/keys [uid] :as block}]
      (assoc block :block/uid (str uid "-embed-" embed-id)
             :block/original-uid uid))
    block))


;; -- DOM ----------------------------------------------------------------

;; TODO: move all these DOM utilities to a .cljs file instead of cljc
(defn scroll-top!
  [element pos]
  (when pos
    (set! (.. element -scrollTop) pos)))


(defn scroll-if-needed
  ;; https://stackoverflow.com/a/45851497
  [element container]
  (when (and element container)
    (let [e-top (.. element -offsetTop)
          e-height (.. element -offsetHeight)
          e-bottom (+ e-top e-height)
          cs-top (.. container -scrollTop)
          c-height (.. container -offsetHeight)
          cs-bottom (+ cs-top c-height)]
      (->> (cond
             (< e-top cs-top)       e-top
             (< cs-bottom e-bottom) (- e-bottom c-height))
           (scroll-top! container)))))


(defn mouse-offset
  "Finds offset between mouse event and container. If container is not passed, use target as container."
  ([e]
   (mouse-offset e (.. e -target)))
  ([e container]
   (let [rect (.. container getBoundingClientRect)
         offset-x (- (.. e -pageX) (.. rect -left))
         offset-y (- (.. e -pageY) (.. rect -top))]
     {:x offset-x :y offset-y})))


(defn vertical-center
  [el]
  (let [rect (.. el getBoundingClientRect)]
    (-> (- (.. rect -bottom)
           (.. rect -top))
        (/ 2))))


(defn is-beyond-rect?
  "Checks if any part of the element is above or below the container's bounding rect"
  [element container]
  (when (and element container)
    (let [el-box (.. element getBoundingClientRect)
          cont-box (.. container getBoundingClientRect)]
      (or
        (> (.. el-box -bottom) (.. cont-box -bottom))
        (< (.. el-box -top) (.. cont-box -top))))))


(defn scroll-into-view
  [element container align-top?]
  (when (is-beyond-rect? element container)
    (.. element (scrollIntoView align-top? {:behavior "auto"}))))


(defn get-dataset-uid
  [el]
  (let [block (when el (.. el (closest ".block-container")))
        uid   (when block (.getAttribute block "data-uid"))]
    uid))


(defn get-dataset-children-uids
  [el]
  (let [block         (when el (.. el (closest ".block-container")))
        children-uids (when block
                        (let [dom-children-uids ^String (.getAttribute block "data-childrenuids")]
                          (when-not (string/blank? dom-children-uids)
                            (-> dom-children-uids
                                (string/split #",")
                                set))))]
    children-uids))


(defn get-caret-position
  [target]
  (let [selectionEnd (.. target -selectionEnd)]
    (js->clj (getCaretCoordinates target selectionEnd) :keywordize-keys true)))


(defn dom-parents
  "This and common-ancestor taken from https://stackoverflow.com/a/5350888."
  [node]
  (loop [nodes [node]
         node node]
    (if (nil? node)
      (reverse nodes)
      (recur (conj nodes node) (.-parentNode node)))))


(defn common-ancestor
  [node1 node2]
  (let [p1 (dom-parents node1)
        p2 (dom-parents node2)]
    (if (not= (first p1) (first p2))
      (throw (js/Error. "No common ancestor!"))
      (let [n (dec (count p1))]
        (loop [i 0]
          (cond
            (not= (nth p1 i nil) (nth p2 i nil))
            (nth p1 (dec i))

            (= i n)
            (js/Error. "No common ancestor after n loops!")

            :else
            (recur (inc i))))))))


(defn destruct-key-down
  [e]
  (let [key   (.. e -keyCode)
        ctrl  (.. e -ctrlKey)
        meta  (.. e -metaKey)
        shift (.. e -shiftKey)
        alt   (.. e -altKey)]
    {:key-code key
     :ctrl     ctrl
     :meta     meta
     :shift    shift
     :alt      alt}))


(defn js-event->val
  [event]
  (.. event -target -value))


;; -- specter --------------------------------------------------------


(defn specter-recursive-path
  "Navigates across maps and lists to find the sub that
   satisfies the function"
  [afn]
  (recursive-path [] p
                  (s/cond-path
                    map? (s/multi-path [s/MAP-VALS p] afn)
                    sequential? [s/ALL p])))


;; OS

(defn get-os
  []
  (let [os (.. js/window -navigator -appVersion)]
    (cond
      (re-find #"Windows" os) :windows
      (re-find #"Mac" os) :mac
      :else :linux)))


(defn is-mac?
  []
  (= (get-os) :mac))


;; Chakra v3 has no color-mode JS state to sync (useColorMode is gone) - its _dark/_light theme
;; conditions resolve from a plain .dark/.light CSS class on an ancestor instead (see
;; @chakra-ui/react's own default conditions: ".dark &" / ":root &, .light &"). Kept alongside
;; Athens's own pre-existing is-theme-dark/is-theme-light classes (used by Athens's own CSS)
;; rather than replacing them, so both class systems stay in sync.
(def ^:private theme-class->color-mode-class
  {"is-theme-dark"  "dark"
   "is-theme-light" "light"})


(defn app-classes
  ([{:keys [os theme-dark?]}]
   (let [theme-class (if theme-dark? "is-theme-dark" "is-theme-light")]
     [(case os
        :windows "os-windows"
        :mac "os-mac"
        :linux "os-linux"
        "os-linux")
      "is-web"
      theme-class
      (theme-class->color-mode-class theme-class)])))


(defn add-body-classes
  [classes]
  (let [cl js/document.body.classList]
    (doseq [class (remove nil? classes)]
      (.add cl class))))


(defn switch-body-classes
  [[from to]]
  (let [cl js/document.body.classList]
    (.add cl to)
    (.remove cl from)
    (when-let [color-mode-to (theme-class->color-mode-class to)]
      (.add cl color-mode-to))
    (when-let [color-mode-from (theme-class->color-mode-class from)]
      (.remove cl color-mode-from))))


(defn shortcut-key?
  "Use meta for mac, ctrl for others."
  [meta ctrl]
  (let [os (get-os)]
    (or (and (= os :mac) meta)
        (and (= os :windows) ctrl)
        (and (= os :linux) ctrl))))


(defn navigate-key?
  "Used to navigate between current and last page
  Use meta for mac, alt for others."
  [{:keys [key-code
           meta
           alt]}]
  (let [os (get-os)]
    (and (#{KeyCodes.LEFT KeyCodes.RIGHT} key-code)
         (or (and (= os :mac) meta)
             (and (= os :windows) alt)
             (and (= os :linux) alt)))))


;; re-frame-10x

(defn re-frame-10x-open?
  []
  (when config/debug?
    (let [el-10x (getElement "--re-frame-10x--")
          display-10x (and el-10x (.. el-10x -style -display))]
      (not (= "none" display-10x)))))


(defn open-10x
  []
  (when config/debug?
    (when-let [el (js/document.querySelector "#--re-frame-10x--")]
      (setProperties el (clj->js {"style" "display: block"})))))


(defn hide-10x
  []
  (when config/debug?
    (when-let [el (js/document.querySelector "#--re-frame-10x--")]
      (setProperties el (clj->js {"style" "display: none"})))))


(defn toggle-10x
  []
  (when config/debug?
    (let [open? (re-frame-10x-open?)]
      (if open?
        (hide-10x)
        (open-10x)))))


(defn athens-version
  []
  (web-utils/version))


;; (not (string/blank? COMMIT_URL)) COMMIT_URL
;; :else "Web"))


;; Local Storage
;; Inspired by intermine/bluegenes:
;; https://github.com/intermine/bluegenes/blob/4589ef8b09b26dcf23d434d4d7d9d56fd01a259f/src/cljs/bluegenes/effects.cljs#L14-L30

(defn local-storage-set!
  "Set v to local storage under k, replacing the value that was there before.
  k is coerced to string, v is written as json-verbose transit."
  [k v]
  (if (some? v)
    (.setItem js/localStorage (str k) (tr/write (tr/writer :json-verbose) v))
    (.removeItem js/localStorage (str k))))


(defn local-storage-get
  "Get value from local storage under k.
  k is coerced to string, v is read as json-verbose transit."
  [k]
  (tr/read (tr/reader :json-verbose) (.getItem js/localStorage (str k))))


;; Narrow-viewport detection for CLJS call sites that can't reach a React
;; hook (useBreakpointValue is TSX-only) - a layout decision (does a
;; multi-column row have room), so viewport width is the correct signal
;; per doc/adr/0028-mobile-responsive-web.md's Rule 1, matching Chakra's
;; own `md` breakpoint (48em) so this agrees with every TSX call site
;; already using useBreakpointValue({base: true, md: false}). Same
;; matchMedia-listener-backed-sub shape as
;; athens.madlibs.stepper/:madlibs.pointer/coarse? - see that namespace's
;; own comment for why a sub, not a hook, is the CLJS-side equivalent.
(defonce ^:private narrow-viewport-mql
  (when (exists? js/window)
    (.matchMedia js/window "(max-width: 47.9375em)")))


(rf/reg-event-db
  :viewport/set-narrow!
  (fn [db [_ narrow?]]
    (assoc db :viewport/narrow? narrow?)))


(rf/reg-sub
  :viewport/narrow?
  (fn [db _]
    (if (contains? db :viewport/narrow?)
      (:viewport/narrow? db)
      (boolean (some-> narrow-viewport-mql .-matches)))))


(defonce narrow-viewport-listener
  (when narrow-viewport-mql
    (.addEventListener narrow-viewport-mql "change"
                       (fn [e] (rf/dispatch [:viewport/set-narrow! (.-matches e)])))))
