(ns ^:no-doc athens.features.editor.impl.events
  "What the editor registers with re-frame: moving the cursor, the subscriptions that
  follow it, and pasting and uploading."
  (:require
    [athens.common-events                :as common-events]
    [athens.common-events.bfs            :as bfs]
    [athens.common-events.graph.ops      :as graph-ops]
    [athens.db                           :as db]
    [athens.events.when-here             :as when-here]
    [athens.features.editor.impl.editing :as editing]
    [athens.features.editor.impl.keydown :as textarea-keydown]
    [athens.lib.editor-elements.core     :as editor-elements]
    [athens.lib.embeds.core              :as embeds]
    [athens.lib.graph-address.core :as graph-address]
    [athens.lib.logging.core             :as log]
    [athens.lib.text-field.core          :as text-field]
    [athens.subs                         :as subs]
    [clojure.string                      :as string]
    [day8.re-frame.async-flow-fx]
    [day8.re-frame.tracing                    :refer-macros [fn-traced]]
    [goog.dom.selection                  :refer [setCursorPosition]]
    [re-frame.core                       :as rf :refer [reg-event-fx]]))


;; Focus the target block's textarea.
;; There can actually be multiple elements with the same #editable-uid-UID HTML id -
;; the same unique datascript block can be rendered multiple times: node-page, right
;; sidebar, linked/unlinked references. athens.lib.editor-elements.core/editor
;; says which one counts.

;; If an index is passed, set cursor to that index.

;; The textarea of a block made a moment ago may not be mounted yet. Then this looks
;; again on the next animation frame.

;; TODO: some issues
;; - auto-focus on textarea
;; - uid sometimes nil

(defn- editing-target-node
  [uid]
  (let [embed-id (embeds/embed-of uid)
        uid      (embeds/own-uid uid)
        exact    (editor-elements/editor (embeds/inside uid embed-id))]
    ;; An embed that renders again has a new id.
    (or exact
        (when embed-id (editor-elements/embedded-editor uid)))))


(defn- focus-editing-target!
  [uid index attempts-left]
  (if-let [el (editing-target-node uid)]
    (do
      (.focus el)
      (when index
        (setCursorPosition el index)))
    (when (pos? attempts-left)
      (js/requestAnimationFrame #(focus-editing-target! uid index (dec attempts-left))))))


(rf/reg-fx
  :editing/focus
  (fn [[uid index]]
    ;; NOTE: Using 99999999999 is a hack, if the previous block has less character than mentioned then the default
    ;;       caret position will be last position. Otherwise, we would have to calculate the no. of characters in the
    ;;       block we are moving to, this calculation would be done on client side and, I am not sure if the calculation
    ;;       would be correct because between calculation on client side and block data on server can change.]
    (let [editing-index (if (= :end index)
                          999999999
                          index)]
      (if (nil? uid)
        ;; Only the editor being left. This runs after the click that ended the
        ;; editing, which may have put focus in another field already.
        (when-let [active-el (.-activeElement js/document)]
          (when (editor-elements/editor? active-el)
            (.blur active-el)))
        ;; Waits up to 10 animation frames for the target to mount.
        (focus-editing-target! uid editing-index 10)))))


;; Note: always prefer a subscription to :editing/is-editing over
;; :editing/uid with a manual check.
;; If you check manually, the component around the subscription will
;; re-render every time :editing/uid changes (aka very often.)
(rf/reg-sub
  :editing/uid
  (fn-traced [db _]
             (subs/editing-uid-value db)))


(rf/reg-sub
  :editing/is-editing
  (fn [_]
    [(rf/subscribe [:editing/uid])])
  (fn [[editing-uid] [_ uid]]
    (= editing-uid uid)))


(reg-event-fx
  :editing/uid
  (fn [{:keys [db]} [_ uid index]]
    {:db            (assoc db :editing/uid uid)
     :editing/focus [uid index]
     ::editing/load-beside uid
     :dispatch-n    [(when uid
                       [:presence/send-update {:block-uid (embeds/own-uid uid)}])]}))


(reg-event-fx
  :editing/first-child
  (fn [_ [_ uid]]
    (when-let [first-block-uid (db/get-first-child-uid uid @db/dsdb)]
      {:dispatch [:editing/uid first-block-uid]})))


(reg-event-fx
  :editing/last-child
  (fn [_ [_ uid]]
    (when-let [last-block-uid (db/get-last-child-uid uid @db/dsdb)]
      {:dispatch [:editing/uid last-block-uid]})))


(reg-event-fx
  :paste-internal
  ;; It goes into the block when that has something in it, and in its place when not.
  [(when-here/needs (fn [_ [_ uid]] [[:block (embeds/own-uid uid)]]))]
  (fn [_ [_ uid local-str internal-representation]]
    (when (seq internal-representation)
      (let [uid        (embeds/own-uid uid)
            op         (bfs/build-paste-op @db/dsdb
                                           uid
                                           local-str
                                           internal-representation)
            event      (common-events/build-atomic-event op)
            focus-uid  (-> (graph-ops/contains-op? op :block/new)
                           first
                           :op/args
                           :block/uid)]
        (log/debug "paste internal event is" (pr-str event))
        {:fx [[:async-flow {:id             :paste-internal-async-flow
                            :db-path        [:async-flow :paste-internal]
                            :first-dispatch [:resolve-transact-forward event]
                            :rules          [{:when   :seen?
                                              :events :fail-resolve-forward-transact
                                              :halt?  true}
                                             {:when       :seen?
                                              :events     :success-resolve-forward-transact
                                              :dispatch-n [(when focus-uid
                                                             [:editing/uid focus-uid])]
                                              :halt?      true}]}]]}))))


(def ^:private image-mime-type-regex
  "The types of image that can be pasted. `textarea-paste` in
  `athens.features.editor.impl.field` has the same pattern."
  #"(?i)^image/(p?jpeg|gif|png)$")


(reg-event-fx
  :paste-image
  (fn [_ [_ items head tail callback]]
    (if-let [file (some-> (first (filter #(re-find image-mime-type-regex (.-type %)) items))
                          .getAsFile)]
      {:api {:method     :post
             :path       "/assets"
             :file       file
             :on-success [:paste-image/success head tail callback]
             :on-failure [:paste-image/failure]}}
      {:toast (clj->js {:status "error"
                        :title "Couldn't paste"
                        :description "No image found in clipboard data."})})))


(defn- asset-address
  [hash]
  (str (graph-address/current-root) "/api/v1/assets/" hash))


(reg-event-fx
  :paste-image/success
  (fn [_ [_ head tail callback {:keys [hash]}]]
    (callback (str head "![](" (asset-address hash) ")" tail))
    {}))


(reg-event-fx
  :paste-image/failure
  (fn [_ _]
    {:toast (clj->js {:status "error"
                      :title "Couldn't paste"
                      :description "Image upload failed - check your connection and try again."})}))


(reg-event-fx
  :upload-attachment
  (fn [_ [_ file target idx]]
    {:api {:method     :post
           :path       "/assets"
           :file       file
           :on-success [:upload-attachment/success target idx]
           :on-failure [:upload-attachment/failure]}}))


(reg-event-fx
  :upload-attachment/success
  (fn [_ [_ target idx {:keys [hash filename content-type]}]]
    ;; execCommand("insertText", ...) (textarea-keydown/replace-selection-with)
    ;; operates on whatever element currently has DOM focus/selection - the
    ;; file picker's own dialog took that away, so it has to be explicitly
    ;; restored to `target` (still a live, valid element - the block wasn't
    ;; unmounted just because a native dialog was open over it) before
    ;; inserting, unlike the paste-image path above, which never loses focus.
    (.focus target)
    (textarea-keydown/set-selection target idx idx)
    (textarea-keydown/replace-selection-with
      (if (string/starts-with? content-type "image/")
        (str "![](" (asset-address hash) ")")
        (str "[" filename "](" (asset-address hash) ")")))
    {}))


(reg-event-fx
  :upload-attachment/failure
  (fn [_ _]
    {:toast (clj->js {:status "error"
                      :title "Couldn't upload"
                      :description "File upload failed - check your connection and try again."})}))


(reg-event-fx
  :paste-verbatim
  (fn [_ [_ uid text]]
    ;; NOTE: use of `value` is questionable, it's the DOM so it's what users sees,
    ;; but what users sees should taken from DB. How would `value` behave with multiple editors?
    (let [{:keys [start
                  value]} (text-field/selected js/document.activeElement)
          block-empty?    (string/blank? value)
          block-start?    (zero? start)
          new-string      (cond
                            block-empty?       text
                            (and (not block-empty?)
                                 block-start?) (str text value)
                            :else              (str (subs value 0 start)
                                                    text
                                                    (subs value start)))
          op              (graph-ops/build-block-save-op @db/dsdb uid new-string)
          event           (common-events/build-atomic-event op)]
      {:fx [[:dispatch [:resolve-transact-forward event]]]})))
