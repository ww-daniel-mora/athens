(ns athens.views
  (:require
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/components/Layout/MainContent" :refer [MainContent]]
    ["/components/Layout/useLayoutState" :refer [LayoutProvider]]
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [Box ChakraProvider Flex VStack HStack Spinner Center]]
    [athens.config]
    [athens.events.auth]
    [athens.style :refer [zoom]]
    [athens.subs]
    [athens.types.user-types.dialogs :as type-dialogs]
    [athens.util :refer [ToastContainer]]
    [athens.views.app-toolbar :as app-toolbar]
    [athens.views.athena :refer [athena-component]]
    [athens.views.comments.rail :as comments-rail]
    [athens.views.editing-bar :refer [editing-bar]]
    [athens.views.help :refer [help-popup]]
    [athens.views.left-sidebar.core :as left-sidebar]
    ;; bare require - needed only for delivery.cljs's own defonce
    ;; watcher/visibility-listener side effects to run (toast/title-badge/
    ;; OS-notification delivery), nothing here calls into it by name
    [athens.views.notifications.delivery]
    [athens.views.pages.auth :as auth-pages]
    [athens.views.pages.core :as pages]
    [athens.views.pages.settings :as settings]
    [athens.views.right-sidebar.core :as right-sidebar]
    [athens.views.right-sidebar.shared :as right-sidebar.shared]
    [re-frame.core :as rf]))


;; Components

(defn alert
  []
  (let [alert- (rf/subscribe [:alert])]
    (when-not (nil? @alert-)
      (js/alert (str @alert-))
      (rf/dispatch [:alert/unset]))))


(defn main
  []
  (let [loading        (rf/subscribe [:loading?])
        boot-ready?    (rf/subscribe [:boot/ready?])
        auth-status    (rf/subscribe [:auth/status])
        right-sidebar-open? (rf/subscribe [:right-sidebar/open])
        right-sidebar-width (rf/subscribe [:right-sidebar/width])
        settings-open? (rf/subscribe [:settings/open?])
        current-route  (rf/subscribe [:current-route])]
    (fn []
      [:div (merge {:style {:display "contents"}
                    :data-athens-ready (str (boolean @boot-ready?))}
                   (zoom))
       [:> ChakraProvider {:value theme}
        [:> Box {:bg "background.basement"}
         ;; v3's <Toaster> reads Chakra's system context (recipes/tokens) internally, so unlike
         ;; v2's createStandaloneToast() it can't render outside ChakraProvider - but the
         ;; toaster store itself (athens.util/toaster, used by (toast ...)) is a plain object
         ;; independent of React, so dispatching a toast before this mounts still queues fine;
         ;; only the visual rendering needs the provider now.
         [ToastContainer]
         [:> ContextMenuProvider
          [:> LayoutProvider {:rightSidebarWidth @right-sidebar-width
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
                             ;; :right-sidebar/open-item (dispatched from
                             ;; many places - block-ref context menus, the
                             ;; kanban card shell's open-in-sidebar button,
                             ;; notifications, router.cljs's own
                             ;; navigation) only ever sets this persisted
                             ;; graph property; none of those call sites
                             ;; know about (or can reach) the ephemeral
                             ;; mobile-drawer boolean useLayoutState.tsx
                             ;; owns. On a narrow viewport the drawer
                             ;; stayed invisibly closed no matter what was
                             ;; opened underneath it (confirmed live: the
                             ;; kanban card's own open-in-sidebar icon
                             ;; appeared to do nothing) - useLayoutState.tsx
                             ;; watches this prop and opens the ephemeral
                             ;; drawer whenever it flips true while narrow,
                             ;; instead of every caller needing its own
                             ;; narrow-viewport awareness.
                             :isRightSidebarPersistedOpen @right-sidebar-open?
                             :rightSidebarItemCount (count (right-sidebar.shared/get-items))
                             :isGraphLoading (boolean @loading)}
           [help-popup]
           [alert]
           [athena-component]
           [type-dialogs/make-type-dialog]
           (cond
             ;; Checked before @loading: a logged-out visitor should see
             ;; the login/invite page, not an indefinite boot spinner - see
             ;; athens.events.auth's :auth/status docstring.
             (= @auth-status :unauthenticated)
             [auth-pages/standalone-page]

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

             :else [:<>
                    (when @settings-open?
                      [settings/page])
                    [:> VStack {:overscrollBehavior "contain"
                                :id "main-layout"
                                :gap 0
                                :overflowY "auto"
                                :height "var(--app-height)"
                                ;; Landscape cutouts. The fixed toolbar and
                                ;; sidebars pad themselves.
                                :pl "var(--safe-area-inset-left)"
                                :pr "var(--safe-area-inset-right)"
                                :bg "background.floor"
                                :transitionDuration "fast"
                                :transitionProperty "background"
                                :transitionTimingFunction "ease-in-out"
                                :align "stretch"
                                :position "relative"}
                     [app-toolbar/app-toolbar]
                     [:> HStack {:overscrollBehavior "contain"
                                 :align "stretch"
                                 :gap 0
                                 :flex 1}
                      [left-sidebar/left-sidebar]
                      [:> MainContent {:rightSidebarWidth @right-sidebar-width
                                       :isRightSidebarOpen @right-sidebar-open?
                                       ;; Reserves the gutter the rail
                                       ;; positions itself into - see
                                       ;; MainContent.tsx's own comment.
                                       :railWidth (if (comments-rail/active?) 320 0)}
                       [pages/view]
                       [comments-rail/comments-rail]]
                      [right-sidebar/right-sidebar]]]
                    [editing-bar]])]]]]])))
