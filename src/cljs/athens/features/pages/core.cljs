(ns athens.features.pages.core
  "The pages of the app: the page of one title or block, the daily notes, the list of
  all pages, and the graph view.

  Events that are called by name:

  - `[:page/new {:title :block-uid :shift? :source}]`: what `create!` sends. It makes
    a missing page with an empty block, whose uid is `:block-uid`, and opens it with
    the editor in that block. It adds nothing to a page that is there, and opens it.
    `:shift?` is `beside?`. With the `:source` `:auto-make-daily-note`, the page does
    not open, and the editor stays closed when the pointer is a finger.
  - `[:daily-note/ensure-day day]`: makes the page of `day` when it is missing. `day`
    is a map as `athens.lib.dates.core/get-day` returns it. Sending it twice makes one
    page with one block.
  - `[:page/rename {:old-name :new-name :callback :gave-up}]`: renames a page, and the
    links to it. It calls `:callback` afterwards. When it cannot load what it needs,
    it calls `:gave-up` instead."
  (:require
    [athens.common.utils                    :as common.utils]
    [athens.features.graph.core             :as graph]
    [athens.features.pages.impl.all-pages   :as all-pages]
    [athens.features.pages.impl.block-page  :as block-page]
    [athens.features.pages.impl.daily-notes :as daily-notes]
    [athens.features.pages.impl.events      :as events]
    [athens.features.pages.impl.graph       :as graph-view]
    [athens.features.pages.impl.node-page   :as node-page]
    [athens.features.pages.impl.page-menu   :as page-menu]
    [athens.features.pages.impl.route       :as route]
    [athens.lib.dates.core                  :as dates]
    [athens.router                          :as router]
    [re-frame.core                          :as rf]))


(defn view
  "Draws the page of the current address. Draws the daily notes for an address that
  has no page of its own."
  []
  (let [route-name (rf/subscribe [:current-route/name])]
    [:<>
     (case @route-name
       :pages         [all-pages/page]
       :page          [:f> route/page]
       :page-by-title [:f> route/page-by-title]
       :graph         [graph-view/page]
       [:f> daily-notes/page])]))


(defn panel
  "Draws a page, a block, or a graph beside the page. `kind` is `:page`, `:block` or
  `:graph`, `uid` is that of the page or block, and `title` is that of a page."
  [kind uid title]
  (case kind
    :graph [graph-view/page uid]
    :page  [node-page/page title {:size "sm"}]
    :block [block-page/page uid {:size "sm"}]))


(defn page-menu
  "Draws the button that opens the menu of the page `title`, as beside its title.
  `openable?` adds an entry that opens the page on its own."
  [title openable?]
  [page-menu/menu title openable?])


(defn day-at-top
  "Returns the title of the day of the daily notes that is at the top edge of the screen, or
  nil while its title is in sight, and on every other page. A view that calls this updates
  when the answer changes."
  []
  (some-> (daily-notes/day-at-top) graph/heading :node/title))


(defn scroll-to-title!
  "Scrolls to the title of the page, and in the daily notes to that of the day at the top edge."
  []
  (if-some [day (daily-notes/day-at-top)]
    (daily-notes/scroll-to-day! day)
    ;; On a narrow screen the layout around the page scrolls.
    (doseq [scroller (array-seq (.querySelectorAll js/document "#main-layout, .main-content"))]
      (.scrollTo scroller 0 0))))


(defn create!
  "Makes a page with this title and opens it, with the editor in its first block. With
  `beside?`, it opens beside the page. When a page has the title, this opens that page
  and adds nothing to it. The page is not made yet when this returns."
  [title beside?]
  (rf/dispatch [:page/new {:title     title
                           :block-uid (common.utils/gen-block-uid)
                           :shift?    beside?}]))


(defn open-days!
  "Opens the daily notes at a day, or at today. `uid` is that of the day. The notes
  start at today without a `uid`, and with one that is not the uid of a day.

  A missing day is made once: the day of `uid`, today, and each earlier day that the
  notes reach."
  ([]
   (open-days! nil))
  ([uid]
   (let [day? (dates/is-daily-note uid)]
     (when day?
       (rf/dispatch [:daily-note/ensure-day (dates/get-day (dates/uid-to-date uid) 0)]))
     (rf/dispatch [::events/reset-days (if day? [uid] [])])
     (router/navigate :home))))


(defn first-day
  "Returns the uid of the day at the top of the daily notes, or nil when they have no
  day yet. With `app-db`, it reads that app state. Without it, a view that calls this
  updates when the answer changes."
  ([]
   @(rf/subscribe [::events/first-day]))
  ([app-db]
   (first (:daily-notes/items app-db))))
