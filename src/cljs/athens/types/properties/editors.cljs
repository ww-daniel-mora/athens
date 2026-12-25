(ns athens.types.properties.editors
  "One editor and one compact pill per property kind
  (athens.types.properties.kinds). Editors read the property's current
  value reactively from the owning block and write through
  :graph/update-in, so any block - typed or not - can use them. They wrap
  the existing pickers (EnumPicker, PropertyDatePicker) rather than
  introducing new controls."
  (:require
    ["/components/Block/EnumPicker"         :refer [EnumPicker]]
    ["/components/Block/PropertyDatePicker" :refer [PropertyDatePicker]]
    ["@chakra-ui/react"                     :refer [Badge Input]]
    [athens.common-db                       :as common-db]
    [athens.common-events.bfs               :as bfs]
    [athens.common-events.graph.ops         :as graph-ops]
    [athens.common.utils                    :as common.utils]
    [athens.db                              :as db]
    [athens.reactive                        :as reactive]
    [athens.types.properties.kinds          :as kinds]
    [clojure.string                         :as str]
    [re-frame.core                          :as rf]))


;; Writes


(defn save-property!
  "Writes raw `value` to `key` on `block-uid`, creating the property block
  if it doesn't exist yet."
  [block-uid key value]
  (rf/dispatch [:graph/update-in [:block/uid block-uid] [key]
                (fn [db uid] [(graph-ops/build-block-save-op db uid value)])]))


(defn create-choice-value!
  "Appends a new allowed value under property `key`'s :property/enum.
  The caller supplies `uid` up front so it can point a block at the new
  value in the same tick, without waiting on a reactive re-read to
  resolve the label back to a uid."
  [key label uid]
  (rf/dispatch [:graph/update-in [:node/title key] [kinds/enum-key]
                (fn [db enum-uid]
                  (let [existing (->> (common-db/get-block-document db [:block/uid enum-uid])
                                      :block/children
                                      (map :block/string)
                                      set)]
                    (when-not (contains? existing label)
                      (bfs/internal-representation->atomic-ops
                        db
                        [{:block/string label :block/uid uid}]
                        {:block/uid enum-uid :relation :last}))))]))


;; Reads


(defn raw-value
  "Reactive raw stored value of `key` on `block-uid` (\"\" when unset)."
  [block-uid key]
  (or (-> (reactive/get-reactive-block-document [:block/uid block-uid])
          :block/properties (get key) :block/string)
      ""))


(defn raw-value-now
  "Non-reactive raw-value, for event handlers."
  [block-uid key]
  (or (-> (common-db/get-block-document @db/dsdb [:block/uid block-uid])
          :block/properties (get key) :block/string)
      ""))


(def unassigned "Unassigned")


;; Editors


(defn- choice-editor
  [{:keys [block-uid key id placeholder on-commit!]}]
  (let [choices (kinds/choice-values-reactive key)
        raw     (raw-value block-uid key)
        label   (or (kinds/display-value "choice" raw choices) "")]
    [:> EnumPicker {:id               id
                    :value            label
                    :options          (mapv :label choices)
                    :placeholder      (or placeholder "Pick a value…")
                    :onCommit         on-commit!
                    :onSelectExisting (fn [picked]
                                        (when-let [uid (some #(when (= picked (:label %)) (:uid %)) choices)]
                                          (save-property! block-uid key (kinds/choice-ref uid))))
                    :onCreateNew      (fn [new-label]
                                        (let [uid (common.utils/gen-block-uid)]
                                          (create-choice-value! key new-label uid)
                                          (save-property! block-uid key (kinds/choice-ref uid))))}]))


(defn- person-editor
  [{:keys [block-uid key id placeholder on-commit!]}]
  (let [directory (map :user/display-name @(rf/subscribe [:users/directory]))
        raw       (raw-value block-uid key)
        current   (or (kinds/person-name raw) "")]
    ;; "Unassigned" is a real, selectable option - the combobox has no
    ;; built-in clear gesture. Skipped if a real user has that name.
    [:> EnumPicker
     {:id               id
      :value            current
      :options          (into (if (some #{unassigned} directory) [] [unassigned]) directory)
      :placeholder      (or placeholder unassigned)
      :creatable        false
      :onCommit         on-commit!
      :onSelectExisting (fn [picked]
                          (let [new-raw (if (= picked unassigned) "" (kinds/person-ref picked))]
                            ;; Only an actual change notifies - re-picking the
                            ;; current person (the highlighted option) must not.
                            (when (not= picked current)
                              (save-property! block-uid key new-raw)
                              (when-not (str/blank? new-raw)
                                (rf/dispatch [:notification-for-person-property block-uid new-raw])))))}]))


(defn- page-editor
  [{:keys [block-uid key id placeholder on-commit!]}]
  (let [raw (raw-value block-uid key)]
    [:> EnumPicker {:id               id
                    :value            (or (kinds/page-title raw) "")
                    :options          (reactive/get-reactive-page-titles)
                    :placeholder      (or placeholder "Pick a page…")
                    :onCommit         on-commit!
                    :onSelectExisting #(save-property! block-uid key (kinds/page-ref %))
                    :onCreateNew      #(save-property! block-uid key (kinds/page-ref %))}]))


(defn- date-editor
  [{:keys [block-uid key id placeholder on-commit!]}]
  [:> PropertyDatePicker {:id          id
                          :value       (raw-value block-uid key)
                          :placeholder placeholder
                          :onChange    (fn [iso]
                                         (save-property! block-uid key iso)
                                         (when on-commit! (on-commit!)))}])


(defn- plain-editor
  "Text and number. Saves on blur and on Enter; Enter also commits."
  [{:keys [block-uid key id placeholder on-commit! kind]}]
  (let [raw (raw-value block-uid key)]
    ^{:key raw}
    [:> Input {:id           id
               :size         "sm"
               :width        (if (= kind "number") "8ch" "24ch")
               :inputMode    (when (= kind "number") "decimal")
               :enterKeyHint "done"
               :defaultValue raw
               :placeholder  placeholder
               :onBlur       (fn [e]
                               (let [v (.. e -target -value)]
                                 (when (not= v raw)
                                   (save-property! block-uid key v))))
               :onKeyDown    (fn [e]
                               (when (= "Enter" (.-key e))
                                 (.preventDefault e)
                                 (.blur (.-target e))
                                 (when on-commit! (on-commit!))))}]))


(defn property-editor
  "Editor for property `key` on `block-uid`, chosen by the property's kind.
  opts: :id (put on the focusable control), :placeholder, :on-commit!
  (called once a value is committed, e.g. to advance a tab-through)."
  [{:keys [key] :as opts}]
  (let [kind (kinds/property-kind-reactive key)
        opts (assoc opts :kind kind)]
    (case kind
      "choice" [choice-editor opts]
      "person" [person-editor opts]
      "page"   [page-editor opts]
      "date"   [date-editor opts]
      [plain-editor opts])))


;; Pills


(defn pill
  "Compact display of a value. Dashed and muted when empty."
  [{:keys [label empty-label on-click]}]
  (let [empty? (str/blank? label)]
    [:> Badge {:size        "sm"
               :variant     (if empty? "outline" "subtle")
               :borderStyle (when empty? "dashed")
               :color       (when empty? "foreground.secondary")
               :whiteSpace  "nowrap"
               :cursor      (when on-click "pointer")
               :onClick     on-click}
     (if empty? empty-label label)]))


(defn property-pill
  "Pill for property `key` on `block-uid`, labelled by kind. Empty slots
  show the property's own name."
  [{:keys [block-uid key on-click]}]
  (let [kind    (kinds/property-kind-reactive key)
        choices (when (= kind "choice") (kinds/choice-values-reactive key))
        raw     (raw-value block-uid key)]
    [pill {:label       (kinds/display-value kind raw choices)
           :empty-label (str/replace key #"^:" "")
           :on-click    on-click}]))
