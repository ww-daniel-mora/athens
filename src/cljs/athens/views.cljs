(ns athens.views
  (:require
    ["/components/App/AppErrorBoundary" :refer [AppErrorBoundary]]
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/components/Layout/MainContent" :refer [MainContent]]
    ["/components/Layout/useLayoutState" :refer [LayoutProvider]]
    ["/components/utils/SimpleAvatar" :refer [PhotosProvider]]
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [Box ChakraProvider Flex VStack HStack Spinner Center]]
    [athens.config]
    [athens.features.bottom-bar.view    :as bottom-bar.view]
    [athens.features.comments.core      :as comments]
    [athens.features.comments.view      :as comments.view]
    [athens.features.dictation.view     :as dictation.view]
    [athens.features.graphs.core        :as graphs]
    [athens.features.graphs.view        :as graphs.view]
    [athens.features.help.view          :as help.view]
    [athens.features.link-offers.view   :as link-offers.view]
    [athens.features.login.view         :as login.view]
    [athens.features.members.view       :as members.view]
    [athens.features.my-tokens.view     :as my-tokens.view]
    [athens.features.notifications.view :as notifications.view]
    [athens.features.page-history.core  :as page-history]
    [athens.features.page-history.view  :as page-history.view]
    [athens.features.pages.core         :as pages]
    [athens.features.people.core        :as people]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.features.right-sidebar.view :as right-sidebar.view]
    [athens.features.server-settings.view :as server-settings.view]
    [athens.features.session.core       :as session]
    [athens.features.themes.core        :as themes]
    [athens.features.types.view         :as types.view]
    [athens.subs]
    [athens.util                        :refer [ToastContainer]]
    [athens.views.app-toolbar           :as app-toolbar]
    [athens.views.athena                :refer [athena-component]]
    [athens.views.left-sidebar.core     :as left-sidebar]
    [athens.views.menu-parts            :as menu-parts]
    [athens.views.pages.settings        :as settings]
    [re-frame.core                      :as rf]))


;; Components

(def ^:private handed-parts
  "The parts of the menus that are views of features, for `menu-parts`."
  {:graph         (fn [_shape] [graphs.view/switcher {:on-settings #(rf/dispatch [:settings/open :people])}])
   :notifications (fn [shape] [notifications.view/button (if (= :row shape) :menu shape)])})


(defn- accounts
  []
  [members.view/card {:graph     (graphs/here)
                      :on-invite #(rf/dispatch [:settings/open :people])}])


(defn- with-photos
  "Every avatar in `child` shows the photo of its person."
  [child]
  [:> PhotosProvider {:photos (js/Map. (into-array (map into-array (people/photos))))}
   child])


(defn main
  []
  (let [loading        (rf/subscribe [:loading?])
        boot-ready?    (rf/subscribe [:boot/ready?])
        settings-open? (rf/subscribe [:settings/open?])
        current-route  (rf/subscribe [:current-route])]
    (fn []
      [:div {:data-athens-ready (str (boolean @boot-ready?))}
       [:> ChakraProvider {:value theme}
        [:> Box {:bg "background.basement"}
         [:> AppErrorBoundary
          ;; v3's <Toaster> reads Chakra's system context (recipes/tokens) internally, so unlike
          ;; v2's createStandaloneToast() it can't render outside ChakraProvider - but the
          ;; toaster store itself (athens.util/toaster, used by (toast ...)) is a plain object
          ;; independent of React, so dispatching a toast before this mounts still queues fine;
          ;; only the visual rendering needs the provider now.
          [ToastContainer]
          [with-photos
           [:> ContextMenuProvider
            [:> LayoutProvider {:rightSidebarWidth (right-sidebar/width)
                                ;; A stable string identity for the current
                                ;; route - closes the mobile drawer on
                                ;; navigation (see useLayoutState.tsx), the
                                ;; same standard nav-drawer UX every mobile
                                ;; app uses. Without this, opening the
                                ;; drawer to search-and-create a page (the
                                ;; search box lives inside it) left it open
                                ;; as a persistent overlay afterward -
                                ;; confirmed live, this is what
                                ;; playwright.mobile.config.ts's own pilot
                                ;; run was actually hitting, not a fresh bug.
                                ;; :path, not (str @current-route)/(pr-str
                                ;; @current-route) - confirmed live that
                                ;; plain `str` on a reitit.core.Match record
                                ;; calls the default Object.toString, not
                                ;; CLJS's pr-str print protocol, producing
                                ;; the literal "[object Object]" for every
                                ;; route - a dependency that never actually
                                ;; changes never re-fires the close effect.
                                ;; :path is already the real, distinct URL
                                ;; path string this route resolves to.
                                :currentRouteKey (:path @current-route)
                                ;; Below md the sidebar is a drawer, and the layout
                                ;; opens it when this turns true or an item is
                                ;; added: whoever opens one need not know the width
                                ;; of the screen.
                                :isRightSidebarPersistedOpen (right-sidebar/open?)
                                :rightSidebarItemCount (right-sidebar/saved-count)
                                :hasLeftMenu (boolean (some #(= :left (val %)) (themes/layout)))
                                :hasSecondLine (boolean (some #(= :second (val %)) (themes/layout)))
                                ;; What was saved before is not opened now.
                                :isGraphLoading (or (boolean @loading) (right-sidebar/loading?))}
             [help.view/popup]
             [athena-component]
             [types.view/make-type-dialog]
             [graphs.view/form]
             (cond
               ;; Checked before @loading: a logged-out visitor should see
               ;; the login/invite page, not an indefinite boot spinner:
               ;; boot waits for a connection that such a visitor does not
               ;; get.
               (= (session/status) :signed-out)
               [login.view/page]

               (graphs/closed?)
               [graphs.view/closed]

               @loading
               [:> Center {:height "var(--app-height)"}
                [:> Flex {:width 28
                          :flexDirection "column"
                          :gap 2
                          :color "foreground.secondary"
                          :borderRadius "lg"
                          :placeItems "center"
                          :placeContent "center"
                          :height 28}
                 [:> Spinner {:size "xl"}]]]

               ;; A fragment takes a leading nil for its props, which would
               ;; move, and so remount, everything after it. Keep the
               ;; conditional child last.
               :else [:<>
                      [:> VStack {:overscrollBehavior "contain"
                                  :id "main-layout"
                                  :gap 0
                                  :overflowY "auto"
                                  :height "var(--layout-height)"
                                  ;; Landscape cutouts. The fixed toolbar and
                                  ;; sidebars pad themselves.
                                  :pl "var(--safe-area-inset-left)"
                                  :pr "var(--safe-area-inset-right)"
                                  :background "var(--backdrop)"
                                  :transitionDuration "fast"
                                  :transitionProperty "background"
                                  :transitionTimingFunction "ease-in-out"
                                  :align "stretch"
                                  :position "relative"}
                       [app-toolbar/app-toolbar handed-parts]
                       [:> HStack {:overscrollBehavior "contain"
                                   :align "stretch"
                                   :gap "var(--panel-gap)"
                                   :p "var(--panel-gap)"
                                   :flex 1}
                        [left-sidebar/left-sidebar handed-parts]
                        [:> MainContent {:rightSidebarWidth (right-sidebar/width)
                                         :isRightSidebarOpen (right-sidebar/open?)
                                         ;; Reserves the gutter the rail
                                         ;; positions itself into - see
                                         ;; MainContent.tsx's own comment.
                                         :railWidth (comments/rail-width)
                                         :references (name (:references (themes/layout)))}
                         (if (page-history/title)
                           [page-history.view/page]
                           [pages/view])
                         [comments.view/rail]]
                        [right-sidebar.view/right-sidebar pages/panel]]]
                      [notifications.view/panel]
                      [bottom-bar.view/bottom-bar (when (menu-parts/bar?) #(menu-parts/bar-parts handed-parts))]
                      [dictation.view/bar]
                      [link-offers.view/card]
                      (when @settings-open?
                        [settings/page {:profile login.view/profile
                                        :tokens  my-tokens.view/card
                                        :agents  graphs.view/agents
                                        :graph   graphs.view/look
                                        :people  graphs.view/people
                                        :members accounts
                                        :graphs  graphs.view/card
                                        :parts   server-settings.view/parts-card
                                        :models  server-settings.view/models
                                        :sign-in server-settings.view/sign-in
                                        :storage server-settings.view/storage
                                        :status  server-settings.view/status-card}])])]]]]]]])))
