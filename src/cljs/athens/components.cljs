(ns athens.components
  (:require
    ["/components/utils/SimpleCheckbox" :refer [SimpleCheckbox]]
    ["@chakra-ui/react"       :refer [Button]]
    [athens.db                :as db]
    [athens.features.graph.core :as graph]
    [athens.parse-renderer    :refer [component]]
    [athens.patterns          :as patterns]
    [athens.types.core        :as types]
    [athens.types.dispatcher  :as block-type-dispatcher]
    [athens.views.blocks.core :as blocks]
    [athens.views.loading     :as loading]
    [re-frame.core            :as rf]))


(defn todo-on-click
  [uid from-str to-str]
  (let [current-block-content (:block/string (db/get-block [:block/uid uid]))
        new-block-content     (patterns/replace-text current-block-content from-str to-str)]
    (rf/dispatch [:block/save {:uid       uid
                               :string    new-block-content
                               :add-time? true
                               :source    :todo-click}])))


(defn span-click-stop
  "Stop clicks from propagating to textarea and thus preventing edit mode
   TODO() - might be a good idea to keep an edit icon at top right
     for every component."
  [children]
  [:span {:style {:display "contents"}
          :on-click (fn [e] (.. e stopPropagation))}
   children])


(defmethod component :todo
  [_content uid]
  [span-click-stop
   [:> SimpleCheckbox {:isChecked false
                       :verticalAlign "middle"
                       :transform "translateY(-1px)"
                       :onChange #(todo-on-click uid #"\{\{\[\[TODO\]\]\}\}" "{{[[DONE]]}}")}]])


(defmethod component :done
  [_content uid]
  [span-click-stop
   [:> SimpleCheckbox {:isChecked   true
                       :verticalAlign "middle"
                       :transform "translateY(-1px)"
                       :onChange #(todo-on-click uid #"\{\{\[\[DONE\]\]\}\}" "{{[[TODO]]}}")}]])


(def ^:private embed-sandbox
  "An embedded page runs as itself, but cannot navigate this one away."
  "allow-scripts allow-same-origin allow-popups allow-forms allow-presentation")


(defmethod component :youtube
  [content _uid]
  [span-click-stop
   [:div.media-16-9
    [:iframe {:src   (str "https://www.youtube.com/embed/" (get (re-find #".*v=([a-zA-Z0-9_\-]+)" content) 1))
              :allow "accelerometer; autoplay; encrypted-media; gyroscope; picture-in-picture"
              ;; YouTube refuses to play without knowing the embedding site.
              :referrerPolicy "strict-origin-when-cross-origin"
              :sandbox embed-sandbox}]]])


(defmethod component :iframe
  [content _uid]
  [span-click-stop
   [:div.media-16-9
    [:iframe {:src     (re-find #"http.*" content)
              :sandbox embed-sandbox}]]])


(defmethod component :self
  [content _uid]
  [span-click-stop
   [:> Button {:variant "link"
               :color "red"}
    content]])


(defmethod component :block-embed
  [content uid]
  ;; bindings are eval only once in with-let
  ;; which is needed to keep embed integrity else it will update on
  ;; each re-render. Similar to ref-comp
  (let [block-uid                       (last (re-find #"\(\((.+)\)\)" content))
        {:keys [block/string node/title]} (graph/heading block-uid)]
    (cond
      (or string title)
      (let [block-type (graph/block-type block-uid)
            ff         @(rf/subscribe [:feature-flags])
            renderer-k (block-type-dispatcher/block-type->protocol-k block-type ff)
            renderer   (block-type-dispatcher/block-type->protocol renderer-k {})]
        ^{:key renderer-k}
        [:f> types/transclusion-view renderer blocks/block-el block-uid {:transcluding-block-uid uid} :embed])

      (graph/loading? :heading block-uid)
      [loading/lines :heading block-uid]

      :else
      ;; roam actually hides the brackets around [[embed]]
      [:span "{{" content "}}"])))
