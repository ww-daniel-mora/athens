(ns ^:no-doc athens.features.help.view
  "The help on screen. Only the page frame uses this."
  (:require
    ["/components/Icons/Icons" :refer [ChatBubbleIcon TimeNowIcon]]
    ["/components/Layout/BackCloses" :refer [BackCloses]]
    ["/components/utils/fullScreenDialog" :refer [fullScreenBelowMd]]
    ["@chakra-ui/react" :refer [Box Button CloseButton Dialog Flex Heading Text]]
    [athens.features.dictation.core :as dictation]
    [athens.features.help.core :as help]
    [athens.features.shortcuts.core :as shortcuts]
    [athens.lib.links.core           :as links]
    [athens.screen :as screen]
    [athens.util :as util]
    [clojure.string :as str]
    [reagent.core :as r]))


(def ^:private problem-url "https://github.com/ww-daniel-mora/athens/issues/new/choose")
(def ^:private changes-url "https://github.com/ww-daniel-mora/athens/blob/main/CHANGELOG.md")


(defn- elsewhere
  "What is about Athens and not in the app."
  []
  [:> Flex {:gap 2 :wrap "wrap" :px 6 :pt 2}
   [:> Button {:asChild true :variant "outline" :size "sm"}
    [:a {:href problem-url :target "_blank" :rel "noreferrer"}
     [:> ChatBubbleIcon] "Report a problem"]]
   [:> Button {:asChild true :variant "outline" :size "sm"}
    [:a {:href changes-url :target "_blank" :rel "noreferrer"}
     [:> TimeNowIcon] "What is new"
     (when-let [version (util/athens-version)]
       [:> Text {:as "span" :className "athens-version" :color "foreground.secondary" :fontWeight "normal"} version])]]])


;; Helpers to create the help content
;; ==========================
(defn- faded-text
  [text]
  [:> Text {:as "span"
            :color "foreground.secondary"
            :fontWeight "normal"}
   text])


(defn- space
  []
  [:> Box  {:as "i"
            :width "0.5em"
            :display "inline-block"
            :marginInline "0.125em"
            :background "currentColor"
            :height "1px"
            :opacity "0.5"}])


(defn- add-keys
  [sequence]
  (doall
    (for [el sequence]
      ^{:keys (hash el)}
      el)))


(defn- example
  [template & args]
  (let [faded-texts    (map #(r/as-element [faded-text %]) args)
        space-component (r/as-element [space])
        insert-spaces   (fn [str-or-vec]
                          (if (and (string? str-or-vec)
                                   (str/includes? str-or-vec "$space"))
                            (into [:<>]
                                  (-> str-or-vec
                                      (str/split #"\$space")
                                      (interleave (repeat space-component))
                                      add-keys))
                            str-or-vec))]
    [:> Text {:fontSize   "sm"
              :fontWeight "semibold"
              :userSelect "all"
              :wordBreak  "break-word"}
     (as-> template t
           (str/split t #"\$text")
           (interleave t (concat faded-texts [nil]))
           (map insert-spaces t)
           (add-keys t)
           (into [:<>] t))]))


;; Help content
;; The examples use a small template language to insert the text (opaque) in the examples.
;; $text -> placeholder that will be replaced with opaque text, there can be many. The args passed
;;          passed after the template will replace the $text placeholders in order
;; $space -> small utility to render a space symbol.
;; ==========================
(def ^:private syntax-groups
  [{:name  "Bidirectional Link, Block References, and Tags"
    :items [{:description "Bidirectional Links"
             :example     [example (links/page-link "$text") "Athens"]}
            {:description "Labeled Bidirectional Link"
             :example     [example "[$text][[$text]]" "AS" "Alice Smith"]}
            {:description "Block Reference"
             :example     [example (links/block-ref "$text") "Block ID"]}
            {:description "Labeled Block Reference"
             :example     [example "[$text](($text))" "Block text" "Block ID"]}
            {:description "Tag"
             :example     [example "#$text" "Athens"]}
            {:description "Tagged Link"
             :example     [example (str "#" (links/page-link "$text")) "Athens"]}]}
   {:name  "Embeds"
    :items [{:description "Block"
             :example     [example "{{[[embed]]:(($text))}}" "reference to a block on a page"]}
            {:description "Image by URL"
             :example     [example "![$text]($text)" "Athens Logo" "https://avatars.githubusercontent.com/u/8952138"]}
            {:description "Youtube  Video"
             :example     [example "{{[[youtube]]:$text]]}}" "https://youtube.com/..."]}
            {:description "Web Page"
             :example     [example "{{iframe:<iframe src=\"$text\"></iframe>}}" "https://github.com/athensresearch/"]}
            {:description "Checkbox"
             :example     [example "{{[[TODO]]}}$space$text" "Label"]}]}
   {:name  "Markdown Formatting"
    :items [{:description "Labeled Link"
             :example     [example "[$text]($text)" "Athens" "http://athensresearch.org/"]}
            {:description "Link"
             :example     [example "<$text>" "http://athensresearch.org/"]}
            {:description "LaTeX"
             :example     [example "$$$text$$" "Your equation or mathematical symbol"]}
            {:description "Inline code"
             :example     [example "`$text`" "Inline Code"]}
            {:description "Highlight"
             :example     [example "^^$text^^" "Athens"]}
            {:description "Italicize"
             :example     [example "__$text__" "Athens"]}
            {:description "Bold"
             :example     [example "**$text**" "Athens"]}
            {:description "Underline"
             :example     [example "--$text--" "Athens"]}
            {:description "Strikethrough"
             :example     [example "~~$text~~" "Athens"]}
            {:description "Heading level 1"
             :example     [example "#$space$text" "Athens"]}
            {:description "Heading level 2"
             :example     [example "##$space$text" "Athens"]}
            {:description "Heading level 3"
             :example     [example "###$space$text" "Athens"]}
            {:description "Heading level 4"
             :example     [example "####$space$text" "Athens"]}
            {:description "Heading level 5"
             :example     [example "#####$space$text" "Athens"]}
            {:description "Heading level 6"
             :example     [example "######$space$text" "Athens"]}]}])


(def ^:private examples
  "What a formatting shortcut looks like, by its id."
  {:bold          [:strong "Athens"]
   :italic        [:i "Athens"]
   :strikethrough [:> Text {:as "span" :textDecoration "line-through"} "Athens"]
   :highlight     [:> Text {:as "span"
                            :background "highlight"
                            :color "highlightContrast"
                            :borderRadius "xs"
                            :padding "0 0.125em"}
                   "Athens"]})


(defn- shortcut-groups
  "The shortcuts that do something here: without a speech service nobody can dictate."
  []
  (let [without (if (dictation/button) #{} #{:dictate})
        shown   (remove (comp without :id) (shortcuts/shortcuts))]
    (vec (for [group (distinct (keep :group shown))]
           {:name  group
            :items (vec (for [shortcut shown
                              :when    (= group (:group shortcut))
                              :let     [example (examples (:id shortcut))]]
                          (cond-> {:description (:name shortcut)
                                   :shortcut    (:keys shortcut)}
                            example (assoc :example example))))}))))


(defn- content
  []
  [{:name   "Syntax",
    :groups syntax-groups}
   {:name   "Keyboard Shortcuts"
    :groups (shortcut-groups)}])


;; Components to render content
;; =============================
(def ^:private mod-key
  (if (util/is-mac?) "⌘" "CTRL"))


(def ^:private alt-key
  (if (util/is-mac?) "⌥" "Alt"))


(defn- shortcut
  [shortcut-str]
  (let [key-to-display (fn [key]
                         (-> key
                             (str/replace #"mod" mod-key)
                             (str/replace #"alt" alt-key)
                             (str/replace #"shift" "⇧")
                             (str/replace #"comma" ",")
                             (str/replace #"minus" "-")
                             (str/replace #"plus" "+")))
        keys           (as-> shortcut-str s
                             (str/split s #"\+")
                             (map key-to-display s))]
    [:> Box {:display "flex"
             :alignItems "center"
             :gap "0.3rem"}

     (doall
       (for [key keys]
         ^{:key key}
         [:> Text {:fontFamily "inherit"
                   :display "inline-flex"
                   :gap "0.3em"
                   :textTransform "uppercase"
                   :fontSize "xs"
                   :paddingInline "0.35em"
                   :background "background.basement"
                   :borderRadius "sm"
                   :fontWeight "semibold"}
          key]))]))


(defn- help-section
  [title & children]
  [:> Box {:as "section"}
   [:> Heading {:as "h2"
                :color "foreground.primary"
                :textTransform "uppercase"
                :letterSpacing "0.06rem"
                :margin 0
                :font-weight 600
                :font-size "100%"
                :padding "1rem 1.5rem"}
    title]
   (doall
     (for [child children]
       ^{:key (hash child)}
       child))])


(defn- help-section-group
  [title & children]
  ;; The dialog itself is already viewport-capped (popup's :maxWidth),
  ;; but a fixed 12rem label column plus 1fr content doesn't shrink below
  ;; the content's min-content width - CSS Grid's `1fr` track has an
  ;; implicit `minmax(auto, 1fr)`, not `minmax(0, 1fr)`, so it overflows
  ;; the dialog rather than wrapping. Below md, stack instead of a fixed
  ;; two-column grid (doc/adr/0028-mobile-responsive-web.md, Rule 1).
  (let [narrow? (screen/narrow?)]
    [:> Box {:display (if narrow? "flex" "grid")
             :flexDirection (when narrow? "column")
             :gap (when narrow? "0.5rem")
             :padding "1.5rem"
             :gridTemplateColumns (when-not narrow? "12rem 1fr")
             :columnGap (when-not narrow? "1rem")
             :borderTop "1px solid"
             :borderColor "separator.divider"}
     [:> Heading {:fontSize "2xl"
                  :as "h3"
                  :margin 0
                  :fontWeight "semibold"}
      title]
     [:div
      (doall
        (for [child children]
          ^{:key (hash child)}
          child))]]))


(defn- help-item
  [item]
  (let [narrow? (screen/narrow?)]
    [:> Box {:borderRadius "md"
             :alignItems (if narrow? "flex-start" "center")
             :display (if narrow? "flex" "grid")
             :flexDirection (when narrow? "column")
             :gap (if narrow? "0.25rem" "1rem")
             :gridTemplateColumns (when-not narrow? "12rem 1fr")
             :padding "0.25rem 0.5rem"
             :css {"&:nth-of-type(odd)"
                   {:bg "background.floor"}}}
     [:> Text {:display "flex"
               :justify-content "space-between"}
      ;; Position of the example changes if there is a shortcut or not.
      (:description item)
      (when (contains? item :shortcut)
        (:example item))]
     (when (not (contains? item :shortcut))
       (:example item))
     (when (contains? item :shortcut)
       [shortcut (:shortcut item)])]))


(defn popup
  "The help over the page, while it is open."
  []
  (let [open? (help/open?)]
    ;; `Dialog` calls `onOpenChange` when Escape, a click outside or the close
    ;; button asks it to close, and not when `:open` changes.
    [:<>
     [:> BackCloses {:open open? :onClose help/toggle!}]
     [:> (.-Root Dialog) {:open           open?
                          :onOpenChange   (fn [details]
                                            (when-not (.-open details)
                                              (help/toggle!)))
                          :scrollBehavior "outside"
                          :size           "full"}
      [:> (.-Backdrop Dialog)]
      [:> (.-Positioner Dialog)
       [:> (.-Content Dialog) (merge (js->clj fullScreenBelowMd :keywordize-keys true)
                                     {:maxWidth {:base "100%" :md "calc(100% - 8rem)"}
                                      :width {:base "100%" :md "max-content"}
                                      :my {:mdDown 0 :md "4rem"}
                                      ;; Its positioner scrolls.
                                      :maxHeight "none"})
        [:> (.-Header Dialog)
         [:> (.-Title Dialog) "Help"]
         [:> (.-CloseTrigger Dialog) {:asChild true}
          [:> CloseButton]]]
        [:> (.-Body Dialog) {:flexDirection "column"}
         [elsewhere]
         (doall
           (for [section (content)]
             ^{:key section}
             [help-section (:name section)
              (doall
                (for [group (:groups section)]
                  ^{:key group}
                  [help-section-group (:name group)
                   (doall
                     (for [item (:items group)]
                       ^{:key item}
                       [help-item item]))]))]))]]]]]))
