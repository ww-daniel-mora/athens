(ns athens.views.left-sidebar.tasks
  (:require
    ["/components/Block/AnimatedTaskRow" :refer [AnimatedTaskRow]]
    ["/components/Block/Taskbox"    :refer [Taskbox]]
    ["/components/Block/TaskSurface" :refer [TaskSurface]]
    ["/components/Empty/Empty"      :refer [Empty
                                            EmptyIcon
                                            EmptyTitle
                                            EmptyMessage]]
    ["/components/Icons/Icons"      :refer [FilterCircleIcon FilterCircleFillIcon CheckboxIcon]]
    ["/components/Widget/Widget"    :refer [Widget WidgetHeader WidgetBody WidgetTitle WidgetToggle]]
    ["@chakra-ui/react"             :refer [Field NativeSelectRoot NativeSelectField Heading PopoverRoot PopoverTrigger PopoverAnchor PopoverPositioner PopoverContent PopoverBody Portal IconButton Link Text VStack]]
    ["framer-motion"                :refer [AnimatePresence]]
    [athens.db                      :as db]
    [athens.parse-renderer          :as parse-renderer]
    [athens.reactive                :as reactive]
    [athens.router                  :as router]
    [athens.types.query.shared      :as query]
    [athens.types.tasks.handlers    :as task-handlers]
    [athens.types.tasks.shared      :as shared]
    [athens.views.left-sidebar.subs :as left-sidebar-subs]
    [re-frame.core                  :as rf]
    [reagent.core                   :as r]))


(defn sidebar-task-el
  [task]
  (let [task-uid      (get task ":block/uid")
        task-title    (get task ":task/title")
        status-uid    (get task ":task/status")
        status-options (->> (shared/find-allowed-statuses)
                            (map (fn [{:block/keys [string]}]
                                   string)))
        status-block  (reactive/get-reactive-block-document [:block/uid status-uid])
        status-string (:block/string status-block)]
    ;; A plain motion.div (AnimatedTaskRow.tsx), not a Chakra Flex with
    ;; `:as (.-div motion)` - see its own docstring for why: mixing a
    ;; Chakra-styled element with framer-motion on the same node is a
    ;; documented-broken combination (chakra-ui/chakra-ui#7062), the same
    ;; root cause behind FieldSlot.tsx's outline bug.
    [:> AnimatedTaskRow {}
     [:> TaskSurface
      {:density "compact"
       :status (r/as-element
                 [:> Taskbox {:options status-options
                              :onChange #(task-handlers/update-task-status task-uid %)
                              :status status-string}])
       :title (r/as-element
                [:> Link {:fontSize  "sm"
                          :py 1
                          :noOfLines 1
                          ;; Nested refs stop propagation in parse-renderer.
                          :onClick #(router/navigate-uid task-uid %)}
                 [parse-renderer/parse-and-render task-title task-uid]])}]]))


(defn- task-flat-map
  [block]
  (let [row (query/block-to-flat-map block)]
    (assoc row
           ":task/status"   (query/parse-for-uid (get row ":task/status"))
           ":task/assignee" (query/parse-for-title (get row ":task/assignee"))
           ":task/page"     (:node/title (db/get-root-parent-page (get row ":block/uid"))))))


(defn sort-tasks-list
  [tasks]
  (sort-by (juxt #(get % ":task/due") #(get % ":task/priority") #(get % ":task/title")) tasks))


(defn my-tasks
  []
  (let [all-tasks            (->> (reactive/get-reactive-instances-of-key-value ":entity/type" "[[athens/task]]")
                                  (map task-flat-map))
        me                   @(rf/subscribe [:presence/current-username])
        max-tasks-shown      (left-sidebar-subs/get-max-tasks)
        get-is-done          (fn [task]
                               (let [status        (get task ":task/status")
                                     status-block  (reactive/get-reactive-block-document [:block/uid status])
                                     status-string (:block/string status-block "(())")]
                                 (or (= status-string "Done")
                                     (= status-string "Cancelled"))))
        is-filtered?         true
        fn-assigned-to-me    (fn [task]
                               (= (str "@" me)
                                  (get task ":task/assignee")))
        tasks-assigned-to-me (filterv fn-assigned-to-me all-tasks)
        incomplete-assigned-to-me (filterv #(not (get-is-done %)) tasks-assigned-to-me)
        grouped-tasks        (group-by #(get % ":task/page") incomplete-assigned-to-me)
        set-num-shown        (fn [num]
                               (rf/dispatch [:left-sidebar.tasks/set-max-tasks num]))
        ;; sort by due date, then priority, then title
        widget-open?         (left-sidebar-subs/get-widget-open? "tasks")]


    [:> Widget {:defaultIsOpen widget-open?}

     ;; Widget header, including settings popover
     [:> PopoverRoot {:positioning {:placement "right-start"} :size "sm"}

      ;; Widget header
      [:> PopoverAnchor
       [:> WidgetHeader {:title "Assigned to Me"
                         :pl 6
                         :pb 2
                         :pr 4}
        [:> PopoverTrigger {:asChild true}
         [:> IconButton {:size "xs"
                         :colorPalette "subtle"
                         :variant "ghost"
                         :aria-label (if is-filtered? "Filter tasks (filtered)" "Filter tasks")}
          (if is-filtered?
            [:> FilterCircleFillIcon]
            [:> FilterCircleIcon])]]

        ;; Count of shown tasks
        [:> Text {:fontSize "xs"
                  :color "foreground.secondary"} (count tasks-assigned-to-me)]

        ;; standard widget toggle
        [:> WidgetToggle {:onClick    #(rf/dispatch [:left-sidebar.widgets/toggle-widget "tasks"])}]]]

      ;; Widget settings popover
      [:> Portal
       [:> PopoverPositioner
        [:> PopoverContent {:width "16em"}
         [:> PopoverBody
          [:> Heading {:size "xs"}
           "Display Settings"]
          [:> VStack {:py 2}
           [:> (.-Root Field) {:display "flex" :flexDirection "row"}
            [:> (.-Label Field) {:flex "1 1 100%" :py 1} "Tasks per page"]
            [:> NativeSelectRoot {:size "xs"}
             [:> NativeSelectField {:value max-tasks-shown
                                    :onChange #(set-num-shown (-> % .-target .-value js/parseInt))}
              [:option {:value 3} "3"]
              [:option {:value 5} "5"]
              [:option {:value 10} "7"]
              [:option {:value 20} "20"]]]]]]]]]]

     ;; Body of the main widget
     [:> WidgetBody {:as VStack
                     :pl 6
                     :pr 4
                     :gap 2
                     :align "stretch"}

      (if (seq tasks-assigned-to-me)
        (doall
          (for [[page tasks] grouped-tasks]

            ;; Per page of tasks... (grouped-tasks is already incomplete-only,
            ;; see incomplete-assigned-to-me above - a page only appears here
            ;; at all if it has at least one incomplete task, and `tasks`
            ;; itself needs no further filtering, so its count matches what's
            ;; actually rendered below.)
            (let [section-open? (left-sidebar-subs/get-task-section-open? page)]

              ^{:key page}
              [:> Widget {:defaultIsOpen section-open?
                          :borderTop "1px solid"
                          :borderColor "separator.divider"
                          :pt 2}
               [:> WidgetHeader {:gap 0}
                [:> WidgetTitle [:> Link {:onClick #(router/navigate-page page %)} page]]
                [:> Text {:className "shown-on-hover" :fontSize "xs" :color "foreground.secondary"} (count tasks)]
                [:> WidgetToggle {:className "shown-on-hover" :onClick #(rf/dispatch [:left-sidebar.tasks.section/toggle page])}]]
               [:> WidgetBody
                [:> AnimatePresence {:initial false}
                 (doall
                   ;; show sorted list of limited number of incomplete tasks
                   (for [task (take max-tasks-shown (sort-tasks-list tasks))]
                     ^{:key (get task ":block/uid")}
                     [:f> sidebar-task-el task]))]]])))

        [:> Empty {:size "sm" :pl 0}
         [:> EmptyIcon {:Icon CheckboxIcon}]
         [:> EmptyTitle "All caught up"]
         [:> EmptyMessage "Tasks assigned to you will appear here."]])]]))
