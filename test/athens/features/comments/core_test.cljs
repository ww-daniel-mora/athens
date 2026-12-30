(ns athens.features.comments.core-test
  "What `comments` promises. Uses only its public functions, on screen."
  (:require
    ["/components/App/ContextMenuContext" :refer [ContextMenuProvider]]
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    ["react" :as react]
    [athens.common-db                     :as common-db]
    [athens.common-events                 :as common-events]
    [athens.common-events.graph.atomic    :as atomic-ops]
    [athens.common-events.graph.ops       :as graph-ops]
    [athens.common-events.resolver.atomic :as atomic-resolver]
    [athens.db                            :as db]
    [athens.effects]
    [athens.events]
    [athens.features.comments.core        :as comments]
    [athens.features.graph.core           :as graph]
    [athens.features.records.core         :as records]
    [athens.features.right-sidebar.core   :as right-sidebar]
    [athens.features.session.core         :as session]
    [athens.router]
    [athens.screen                        :as screen]
    [athens.subs]
    [athens.util                          :as util]
    [athens.views.pages.settings]
    [cljs.test                            :refer-macros [async deftest is testing use-fixtures]]
    [clojure.string                       :as str]
    [datascript.core                      :as d]
    [day8.re-frame.test                   :refer-macros [run-test-sync]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]
    [reagent.core                         :as r]
    [reagent.dom.client                   :as rdom]))


;; Uids like the app's own.
(def ^:private note "a1f3c9e20")
(def ^:private other "c05e8b6d4")


(def ^:private saved (atom nil))
(def ^:private wide (r/atom false))
(def ^:private sent (atom []))
(def ^:private clock (atom 0))


(def ^:private user-of
  {"Ada" "u-ada", "Grace" "u-grace", "Linus" "u-linus"})


(defn- apply!
  "Applies the event as the person who is signed in would send it."
  [event]
  (let [me (:user/display-name (session/me @rf-db/app-db) "Ada")]
    (atomic-resolver/resolve-transact! db/dsdb (assoc event
                                                      :event/presence-id me
                                                      :event/user-uid (user-of me)
                                                      :event/create-time (swap! clock + 1000)))))


(defn- edit-graph!
  [op]
  (apply! (common-events/build-atomic-event op)))


(use-fixtures :each
  {:before (fn []
             (reset! saved {:dsdb @db/dsdb :act (.-IS_REACT_ACT_ENVIRONMENT js/globalThis)})
             (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) true)
             (reset! wide false)
             (reset! sent [])
             (graph/forget!)
             (d/reset-conn! db/dsdb @(common-db/create-conn))
             (graph/follow!))
   :after  (fn []
             (graph/pause!)
             (graph/forget!)
             (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) (:act @saved))
             (d/reset-conn! db/dsdb (:dsdb @saved)))})


(defn- sign-in!
  [me]
  (swap! rf-db/app-db session/account-changed {:user/uid (user-of me) :user/display-name me}))


(defn- set-up!
  "Leaves Ada signed in to an Athens with comments, with a page of two blocks that
  Linus wrote."
  []
  (reset! rf-db/app-db (session/parts-changed
                         {:something       "else"
                          :selected-db     {:url "here"}
                          :current-route   {:data {:name :page}}
                          :users/directory (vec (for [[name uid] user-of]
                                                  {:user/uid uid :user/display-name name}))}
                         {:comments true :notifications true}))
  (rf/clear-subscription-cache!)
  (graph/forget!)
  (d/reset-conn! db/dsdb @(common-db/create-conn))
  (reset! sent [])
  (rf/reg-fx :athens.features.sync.impl.effects/send! (constantly nil))
  (rf/reg-event-fx :resolve-transact-forward
                   (fn [_ [_ event]]
                     (swap! sent conj event)
                     (apply! event)
                     nil))
  (sign-in! "Linus")
  (edit-graph! (atomic-ops/make-page-new-op "Notes"))
  (doseq [uid [note other]]
    (edit-graph! (atomic-ops/make-block-new-op uid {:page/title "Notes" :relation :last}))
    (edit-graph! (graph-ops/build-block-save-op @db/dsdb uid (str "text of " uid))))
  (sign-in! "Ada"))


(defn- with-comments
  "Runs `check` after `set-up!`, on a narrow window unless it widens it."
  [check]
  (run-test-sync
    (set-up!)
    (with-redefs [screen/matches? (fn [query] (and (= "(min-width: 1100px)" query) @wide))]
      (check))))


(defn- act!
  [f]
  (react/act (fn [] (f) (r/flush) js/undefined)))


(defn- panel-of
  [uid]
  [comments/panel uid (:block/properties (graph/block uid))])


(defn- chip-of
  [uid]
  [comments/chip (:block/properties (graph/block uid))])


(defn- framed
  "`view` with what the page frame gives it."
  [view]
  [:> ChakraProvider {:value theme}
   [:> ContextMenuProvider view]])


(defn- on-screen
  "Calls `check` with the element that `view` is drawn in."
  [view check]
  (let [container (.createElement js/document "div")
        root      (atom nil)]
    (.appendChild js/document.body container)
    (reset! root (rdom/create-root container))
    (try
      (act! #(rdom/render @root (framed view)))
      (check container)
      (finally
        (act! #(rdom/unmount @root))
        (.remove container)))))


(defn- all
  [^js element selector]
  (array-seq (.querySelectorAll element selector)))


(defn- panels
  [container]
  (all container ".comments-panel"))


(defn- composers
  [container]
  (all container "textarea[placeholder='Write your comment here']"))


(defn- button
  [container text]
  (first (filter #(= text (.-textContent %)) (all container "button"))))


(defn- tap!
  "Focuses and clicks, as a pointer does."
  [^js element]
  (is (some? element) "there is something to tap")
  (act! (fn []
          (some-> element .focus)
          (some-> element .click))))


(defn- type!
  [textarea text]
  (is (some? textarea) "there is a field to type in")
  (act! (fn []
          (some-> ^js textarea .focus)
          (when textarea
            (.call (.-set (js/Object.getOwnPropertyDescriptor js/HTMLTextAreaElement.prototype "value")) textarea text)
            (.dispatchEvent textarea (js/Event. "input" #js {:bubbles true}))))))


(defn- press!
  "Presses Enter in `textarea`, with Ctrl when `ctrl?`."
  ([textarea]
   (press! textarea false))
  ([textarea ctrl?]
   (act! #(some-> ^js textarea (.dispatchEvent (js/KeyboardEvent. "keydown" #js {:key "Enter" :keyCode 13 :ctrlKey ctrl? :bubbles true :cancelable true}))))))


(defn- press-as-a-person-does!
  "Presses Enter with no `act`, so that the screen follows as in the app."
  [textarea]
  (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) false)
  (.dispatchEvent textarea (js/KeyboardEvent. "keydown" #js {:key "Enter" :keyCode 13 :bubbles true :cancelable true}))
  (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) true))


(defn- send!
  "Writes a comment in the last composer on screen, and sends it."
  [container text]
  (let [composer (last (composers container))]
    (type! composer text)
    (press! composer)))


(defn- compose!
  [uid]
  (act! #(comments/compose! uid)))


(defn- property
  [uid k]
  (get (common-db/get-block-property-document @db/dsdb [:block/uid uid]) k))


(defn- children
  [block]
  (sort-by :block/order (:block/children block)))


(defn- threads-of
  "The threads of a block, as the graph has them."
  [uid]
  (children (property uid ":comment/threads")))


(defn- texts
  [thread]
  (map :block/string (children thread)))


(defn- in-thread
  "The strings under one property of the first thread of a block."
  [uid k]
  (->> (get (:block/properties (first (threads-of uid))) k)
       children
       (map :block/string)))


(defn- told
  "The kinds of the notifications of a person."
  [person]
  (let [inbox (get-in (common-db/get-page-document @db/dsdb [:node/title (str "@" person)])
                      [:block/properties "athens/inbox" :block/uid])]
    (for [uid (when inbox (common-db/get-children-uids @db/dsdb [:block/uid inbox]))]
      (:block/string (property uid "athens/notification/type")))))


(defn- op-types
  [event]
  (->> (tree-seq coll? seq event)
       (keep #(when (map? %) (:op/type %)))
       set))


(defn- in-turn
  "Calls each of these once the screen has what the one before it waits for. A step
  is `[ready? f]`, and `f` is called also when it is not ready after 3 seconds."
  [steps]
  (when-some [[[ready? f] & more] (seq steps)]
    (let [end  (+ (js/Date.now) 3000)
          look (fn look
                 []
                 (if (or (ready?) (< end (js/Date.now)))
                   (do (f) (in-turn more))
                   (js/setTimeout look 20)))]
      (js/setTimeout look 20))))


(defn- menu-item
  [text]
  (first (filter #(= text (str/trim (.-textContent %))) (all js/document "[role=menuitem]"))))


;; A conversation as people can have it, written through the panel.
(defn- talk!
  [container]
  (compose! note)
  (send! container "first"))


(deftest whether-there-are-comments
  (with-comments
    (fn []
      (testing "is yes where this Athens has them"
        (is (true? (boolean (comments/enabled?)))))
      (testing "is no otherwise, and a view follows"
        (let [seen (atom [])
              view (r/track! #(swap! seen conj (boolean (comments/enabled?))))]
          (doseq [features [{:comments false} {} {:comments true}]]
            (swap! rf-db/app-db session/parts-changed features)
            (r/flush))
          (is (= [true false true] (dedupe @seen)))
          (r/dispose! view))))))


(deftest writing-a-new-conversation
  (with-comments
    (fn []
      (on-screen
        [:<> [:div.first [panel-of note]] [:div.second [panel-of other]]]
        (fn [container]
          (let [before @db/dsdb
                first-el (.querySelector container ".first")
                second-el (.querySelector container ".second")]
            (testing "compose! opens a box for the block, and changes nothing in the graph"
              (compose! note)
              (is (= [1 0] [(count (composers first-el)) (count (composers second-el))]))
              (is (= before @db/dsdb)))
            (testing "one box is open at a time"
              (compose! other)
              (is (= [0 1] [(count (composers first-el)) (count (composers second-el))])))
            (testing "the graph has the thread once its first comment is sent"
              (send! second-el "hello")
              (is (= [["hello"]] (map texts (threads-of other))))
              (is (= "else" (:something @rf-db/app-db))))))))))


(deftest the-names-in-the-graph
  (with-comments
    (fn []
      (on-screen
        [panel-of note]
        (fn [container]
          (compose! note)
          (send! container "ask [[@Grace]]")
          (let [thread (first (threads-of note))]
            (testing "a thread and its comment have the stored names"
              (is (= "[[athens/comment-thread]]" (:block/string (property (:block/uid thread) ":entity/type"))))
              (is (= "[[athens/comment]]" (:block/string (property (:block/uid (first (children thread))) ":entity/type"))))
              (is (= #{"[[@Ada]]" "[[@Grace]]" "[[@Linus]]"}
                     (set (in-thread note "athens/comment-thread/members"))
                     (set (in-thread note "athens/comment-thread/subscribers")))))
            (testing "the saved op types are these"
              (is (= #{:composite/consequence :new-thread :new-comment :comment-notif-op}
                     (set (filter #{:composite/consequence :new-thread :new-comment :comment-notif-op} (op-types (last @sent))))))
              (is (= 1 (count @sent)) "one write is one event"))
            (testing "resolving keeps the thread and says so"
              (tap! (button container "Resolve"))
              (is (= "true" (:block/string (property (:block/uid thread) "athens/comment-thread/resolved"))))
              (is (= ["ask [[@Grace]]"] (texts (first (threads-of note))))))
            (testing "a resolved thread can be shown and opened again"
              (is (nil? (.querySelector container ".thread-header")))
              (tap! (button container "1 resolved · Show"))
              (tap! (button container "Reopen"))
              (is (= "false" (:block/string (property (:block/uid thread) "athens/comment-thread/resolved")))))
            (testing "unfollowing removes the subscriber and keeps the member"
              (tap! (button container "Unfollow"))
              (is (= #{"[[@Grace]]" "[[@Linus]]"} (set (in-thread note "athens/comment-thread/subscribers"))))
              (is (= #{"[[@Ada]]" "[[@Grace]]" "[[@Linus]]"} (set (in-thread note "athens/comment-thread/members"))))
              (is (contains? (op-types (last @sent)) :comment/unsubscribe))
              (is (nil? (button container "Unfollow"))))))))))


(deftest changing-a-comment
  (async done
         (let [restore   (rf/make-restore-fn)
               app-db    @rf-db/app-db
               matches   screen/matches?
               container (.createElement js/document "div")
               _         (do (set! screen/matches? (constantly false))
                             (set-up!))
               _         (.appendChild js/document.body container)
               root      (rdom/create-root container)
               ;; Without `act`, which does not wait for a menu to open.
               _         (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) false)
               ;; Nothing to click fails the assertion after it, and not the run.
               click     (fn [^js element]
                           (some-> element .focus)
                           (some-> element .click))
               actions   #(click (.querySelector container "[aria-label='Comment actions']"))
               the-comment #(first (children (first (threads-of note))))]
           (rdom/render root (framed [panel-of note]))
           (let [now          (constantly true)
                 element      #(.querySelector container "[aria-label='Comment actions']")
                 composer     #(first (composers container))
                 editor       (fn [] (first (filter #(= "typo" (.-value %)) (all container "textarea"))))
                 has          (fn [text] #(menu-item text))]
             (in-turn
               [[now #(comments/compose! note)]
                [#(and (composer) (identical? (composer) (.-activeElement js/document)))
                 (fn []
                   (testing "the box that compose! opens takes the cursor"
                     (is (identical? (composer) (.-activeElement js/document))))
                   (let [box (composer)]
                     (type! box "typo")
                     (press! box)))]
                [element actions]
                [(has "Edit")
                 (fn []
                   (testing "the menu of a comment offers no reactions when this Athens has them off"
                     (is (nil? (menu-item "👍")))
                     (is (nil? (.querySelector js/document "[role=separator]")))
                     (is (some? (menu-item "Copy comment ref")))
                     (is (some? (menu-item "Delete"))))
                   (click (menu-item "Edit")))]
                [editor (fn []
                          (let [field (editor)]
                            (type! field "fixed")
                            ;; Ctrl+Enter saves too.
                            (press! field true)))]
                [#(and (element) (str/includes? (.-textContent container) "(edited)"))
                 (fn []
                   (testing "a changed comment has the new text, and the stored name that says so"
                     (is (= ["fixed"] (texts (first (threads-of note)))))
                     (is (some? (property (:block/uid (the-comment)) "athens/comment/edited")))
                     (is (str/includes? (.-textContent container) "(edited)")))
                   (actions))]
                [(has "Delete") #(click (menu-item "Delete"))]
                [#(empty? (texts (first (threads-of note))))
                 (fn []
                   (testing "its author can delete it"
                     (is (= [] (texts (first (threads-of note))))))
                   (rdom/unmount root)
                   (.remove container)
                   (set! screen/matches? matches)
                   (restore)
                   (reset! rf-db/app-db app-db)
                   (done))]])))))


(deftest the-reactions-of-a-comment
  (with-comments
    (fn []
      (swap! rf-db/app-db #(session/parts-changed % (assoc (session/parts %) :reactions true)))
      (on-screen
        [panel-of note]
        (fn [container]
          (talk! container)
          (let [uid         (:block/uid (first (children (first (threads-of note)))))
                [leaf path] (graph-ops/build-path @db/dsdb uid [":reactions" "👍" "u-grace"])
                reacted     #(filter (fn [b] (str/starts-with? (.-textContent b) "👍"))
                                     (all container ".block-reactions button"))]
            (testing "a comment draws its reactions"
              (is (empty? (reacted)))
              (act! (fn []
                      (run! edit-graph! path)
                      (edit-graph! (graph-ops/build-block-save-op @db/dsdb leaf ""))))
              (is (= ["👍1"] (map #(.-textContent %) (reacted)))))))))))


(deftest the-menu-of-another-persons-comment
  (async done
         (let [restore   (rf/make-restore-fn)
               app-db    @rf-db/app-db
               matches   screen/matches?
               container (.createElement js/document "div")
               _         (do (set! screen/matches? (constantly false))
                             (set-up!)
                             (swap! rf-db/app-db #(session/parts-changed % (assoc (session/parts %) :reactions true)))
                             (sign-in! "Linus"))
               _         (.appendChild js/document.body container)
               root      (rdom/create-root container)
               _         (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) false)
               element   #(.querySelector container "[aria-label='Comment actions']")
               composer  #(first (composers container))]
           (rdom/render root (framed [panel-of note]))
           (in-turn
             [[(constantly true) #(comments/compose! note)]
              [composer (fn []
                          (let [box (composer)]
                            (type! box "not yours")
                            (press! box)))]
              [element (fn []
                         (sign-in! "Ada")
                         (r/flush)
                         (some-> ^js (element) .focus)
                         (some-> ^js (element) .click))]
              [#(menu-item "Copy comment ref")
               (fn []
                 (testing "someone else's comment offers no Edit and no Delete"
                   (is (some? (menu-item "Copy comment ref")))
                   (is (nil? (menu-item "Edit")))
                   (is (nil? (menu-item "Delete"))))
                 (testing "the menu of a comment offers reactions when this Athens has them on"
                   (is (some? (menu-item "👍")))
                   (is (some? (.querySelector js/document "[role=separator]"))))
                 (rdom/unmount root)
                 (.remove container)
                 (set! screen/matches? matches)
                 (restore)
                 (reset! rf-db/app-db app-db)
                 (done))]]))))


(deftest who-hears-of-a-comment
  (with-comments
    (fn []
      (on-screen
        [:<> [panel-of note] [panel-of other]]
        (fn [container]
          (testing "the author of the block and those named are told once each, also when both"
            (compose! note)
            (send! container "look [[@Linus]] and [[@Grace]] and [[@Grace]]")
            (is (= ["[[athens/notification/type/comment]]"] (told "Linus")))
            (is (= ["[[athens/notification/type/comment]]"] (told "Grace")))
            (is (= [] (told "Ada"))))
          (testing "a reply tells the subscribers and those it names, who are then members"
            (swap! rf-db/app-db update :users/directory conj {:user/uid "u-alan" :user/display-name "Alan"})
            (sign-in! "Grace")
            (send! container "and you [[@Alan]]")
            (is (= 1 (count (told "Ada"))))
            (is (= 2 (count (told "Linus"))))
            (is (= 1 (count (told "Alan"))))
            (is (= 1 (count (told "Grace"))))
            (is (= ["[[@Ada]]" "[[@Alan]]" "[[@Grace]]" "[[@Linus]]"]
                   (sort (in-thread note "athens/comment-thread/members"))
                   (sort (in-thread note "athens/comment-thread/subscribers")))))
          (testing "the author of the block hears of its first comment, also when it names nobody"
            (sign-in! "Ada")
            (compose! other)
            (send! container "hello")
            (is (= 3 (count (told "Linus"))))
            (is (= 1 (count (told "Alan"))))))))))


(deftest a-second-thread
  (with-comments
    (fn []
      ;; The old shape: the property is itself the one thread.
      (doseq [op (let [[uid path] (graph-ops/build-path @db/dsdb note [":comment/threads"])]
                   (concat path
                           [(graph-ops/build-block-save-op @db/dsdb uid "")]))]
        (edit-graph! op))
      (let [legacy (:block/uid (property note ":comment/threads"))
            [type-uid type-path] (graph-ops/build-path @db/dsdb legacy [":entity/type"])]
        (run! edit-graph! type-path)
        (edit-graph! (graph-ops/build-block-save-op @db/dsdb type-uid "[[athens/comment-thread]]"))
        (doseq [k ["athens/comment-thread/members" "athens/comment-thread/subscribers"]]
          (let [[prop-uid path] (graph-ops/build-path @db/dsdb legacy [k])]
            (run! edit-graph! path)
            (edit-graph! (graph-ops/build-block-save-op @db/dsdb prop-uid ""))))
        (edit-graph! (atomic-ops/make-block-new-op "d4b6f190a" {:block/uid legacy :relation :last}))
        (edit-graph! (graph-ops/build-block-save-op @db/dsdb "d4b6f190a" "old"))
        (on-screen
          [panel-of note]
          (fn [container]
            (testing "a block with the old shape of one thread draws it, and keeps its shape"
              (is (= 1 (count (all container ".thread-header"))))
              (is (= legacy (:block/uid (property note ":comment/threads")))))
            (testing "a reply leaves the old shape"
              (tap! (.querySelector container ".thread-header button[aria-expanded]"))
              (send! container "reply")
              (is (= legacy (:block/uid (property note ":comment/threads")))))
            (testing "a second thread changes it into the block with the threads"
              (tap! (button container "+ Start new thread"))
              (send! container "new")
              (is (= [["old" "reply"] ["new"]] (map texts (threads-of note))))
              (is (= legacy (:block/uid (first (threads-of note))))))))))))


;; As a program that uses the API can make one.
(deftest a-thread-without-members
  (with-comments
    (fn []
      (doseq [[uid parent type] [["d4b6f190a" note ":comment/threads"]]
              :let [[prop-uid path] (graph-ops/build-path @db/dsdb parent [type])]]
        (run! edit-graph! path)
        (edit-graph! (atomic-ops/make-block-new-op uid {:block/uid prop-uid :relation :last})))
      (let [[type-uid path] (graph-ops/build-path @db/dsdb "d4b6f190a" [":entity/type"])]
        (run! edit-graph! path)
        (edit-graph! (graph-ops/build-block-save-op @db/dsdb type-uid "[[athens/comment-thread]]")))
      (edit-graph! (atomic-ops/make-block-new-op "e5c7a201b" {:block/uid "d4b6f190a" :relation :last}))
      (edit-graph! (graph-ops/build-block-save-op @db/dsdb "e5c7a201b" "old"))
      (on-screen
        [panel-of note]
        (fn [container]
          (tap! (.querySelector container ".thread-header button[aria-expanded]"))
          (testing "takes a reply, and its author and those it names become members"
            (send! container "hello [[@Grace]]")
            (is (= [["old" "hello [[@Grace]]"]] (map texts (threads-of note))))
            (is (= ["[[@Ada]]" "[[@Grace]]"]
                   (in-thread note "athens/comment-thread/members")
                   (in-thread note "athens/comment-thread/subscribers"))))
          (testing "and nobody twice"
            (send! container "again [[@Grace]] [[@Ada]]")
            (is (= ["[[@Ada]]" "[[@Grace]]"]
                   (in-thread note "athens/comment-thread/members")
                   (in-thread note "athens/comment-thread/subscribers")))))))))


(deftest a-block-without-an-author
  (with-comments
    (fn []
      (d/transact! db/dsdb [[:db.fn/retractAttribute [:block/uid note] :block/create]])
      (on-screen
        [panel-of note]
        (fn [container]
          (testing "has comments, and makes nobody without a name a member"
            (compose! note)
            (send! container "first")
            (is (= [["first"]] (map texts (threads-of note))))
            (is (= ["[[@Ada]]"] (in-thread note "athens/comment-thread/members")))
            (is (nil? (common-db/get-page-uid @db/dsdb "@")))))))))


(deftest an-empty-box-that-loses-the-focus
  (with-comments
    (fn []
      (on-screen
        [:<> [panel-of note] [panel-of other]]
        (fn [container]
          (talk! container)
          (let [reply-box (first (composers container))]
            (act! #(.focus reply-box))
            (compose! other)
            (testing "leaves the box that opened for another block"
              (act! #(.blur reply-box))
              (is (= 2 (count (composers container))))))
          (testing "closes when it is for a new thread"
            (let [new-box (last (composers container))]
              (act! #(.focus new-box))
              (act! #(.blur new-box))
              (is (= 1 (count (composers container)))))))))))


(deftest sending-from-the-box
  (with-comments
    (fn []
      (on-screen
        [panel-of note]
        (fn [container]
          (compose! note)
          (let [box (first (panels container))
                thread-el (.-firstElementChild box)
                composer (first (composers container))]
            (testing "Ctrl+Enter sends, and writes no TODO"
              (type! composer "one")
              (press! composer true)
              (is (= [["one"]] (map texts (threads-of note)))))
            (testing "the thread stays the same component when the first comment makes it"
              (is (identical? thread-el (.-firstElementChild (first (panels container))))))
            (testing "the next box is empty and has the cursor before the key returns"
              (type! (first (composers container)) "two")
              (press-as-a-person-does! (first (composers container)))
              (let [next-box (.-activeElement js/document)]
                (is (= "" (.-value next-box)))
                (is (= "Write your comment here" (.getAttribute next-box "placeholder")))))
            (testing "an empty text is not sent"
              (send! container "   ")
              (is (= [["one" "two"]] (map texts (threads-of note))))))))))
  (testing "text stays in the box until the block is here"
    (with-comments
      (fn []
        (let [server @db/dsdb
              change {:put (vec (records/pages server))}
              toast  util/toast]
          (d/reset-conn! db/dsdb (records/graph (records/pages server)))
          (graph/told! @db/dsdb change change)
          (set! util/toast (constantly nil))
          (try
            (on-screen
              [panel-of note]
              (fn [container]
                (compose! note)
                (send! container "kept")
                (is (= "kept" (.-value (first (composers container)))))
                (is (= [] @sent))))
            (finally
              (set! util/toast toast))))))))


(deftest showing-and-hiding
  (with-comments
    (fn []
      (on-screen
        [:<> [:div.chip [chip-of note]] [:div.panel [panel-of note]]]
        (fn [container]
          (talk! container)
          (let [panel #(.querySelector container ".panel .comments-panel")
                seen  (atom [])
                view  (r/track! #(swap! seen conj (comments/shown?)))]
            (testing "conversations are shown until someone hides them"
              (is (true? (comments/shown?)))
              (is (some? (panel))))
            (testing "toggle! hides them, keeps the setting in the browser, and closes the box"
              (act! comments/toggle!)
              (is (false? (comments/shown?)))
              (is (false? (get-in @rf-db/app-db [:athens/persist :settings :show-comments?])))
              (is (nil? (panel))))
            (testing "a box shows also while they are hidden"
              (compose! note)
              (is (= 1 (count (composers container))))
              (is (false? (comments/shown?))))
            (testing "toggle! shows them again, and a view follows"
              (act! comments/toggle!)
              (is (some? (panel)))
              (is (= [true false true] @seen)))
            (testing "toggle! that shows them leaves an open box"
              (is (= 1 (count (composers container)))))
            (testing "the mark stays while they are hidden, and a tap shows them"
              (act! comments/toggle!)
              (is (nil? (panel)))
              (tap! (.querySelector container ".comment-chip"))
              (is (true? (comments/shown?)))
              (is (some? (panel))))
            (r/dispose! view)))))))


(deftest the-mark-on-a-block
  (with-comments
    (fn []
      (on-screen
        [:<> [:div.chip [chip-of note]] [:div.other [chip-of other]] [:div.panel [panel-of note]]]
        (fn [container]
          (let [chip #(.querySelector container ".chip .comment-chip")]
            (testing "draws nothing without a thread"
              (is (nil? (chip))))
            (talk! container)
            (send! container "second")
            (tap! (button container "+ Start new thread"))
            (send! container "third")
            (testing "has the number of comments of all its threads"
              (is (= "3 comments, unresolved" (.getAttribute (chip) "aria-label")))
              (is (nil? (.querySelector container ".other .comment-chip"))))
            (testing "says unresolved while any thread is, and not after the last"
              (tap! (button container "Resolve"))
              (is (= "3 comments, unresolved" (.getAttribute (chip) "aria-label")))
              (tap! (button container "Resolve"))
              (is (= "3 comments" (.getAttribute (chip) "aria-label"))))
            (testing "shows each person who takes part once, also one in two threads"
              (is (= 2 (count (all (chip) "[data-scope=avatar][data-part=root]")))))
            (testing "draws nothing when this Athens has no comments"
              (act! #(swap! rf-db/app-db session/parts-changed {:comments false}))
              (is (nil? (chip))))))))))


(deftest the-conversations-of-a-block
  (with-comments
    (fn []
      (on-screen
        [:<> [:div.first [panel-of note]] [:div.second [panel-of other]]]
        (fn [container]
          (let [first-el  (.querySelector container ".first")
                second-el (.querySelector container ".second")]
            (testing "draws nothing without a thread or a box"
              (is (= "" (.-textContent container)))
              (is (empty? (panels container))))
            (talk! first-el)
            (testing "draws each thread, a box to reply in, and no other block's"
              (tap! (button first-el "+ Start new thread"))
              (send! first-el "another")
              (is (= 2 (count (all first-el ".thread-header"))))
              (is (= 2 (count (composers first-el))))
              (is (str/includes? (.-textContent first-el) "first"))
              (is (str/includes? (.-textContent first-el) "another"))
              (is (empty? (panels second-el))))
            (testing "draws nothing when this Athens has no comments, also with a box"
              (compose! other)
              (act! #(swap! rf-db/app-db session/parts-changed {:comments false}))
              (is (empty? (panels container))))))))))


(deftest the-margin
  (with-comments
    (fn []
      (reset! wide true)
      (testing "needs 320 pixels"
        (is (= 320 (comments/rail-width))))
      (testing "needs none on a window narrower than 1100px"
        (reset! wide false)
        (is (= 0 (comments/rail-width)))
        (reset! wide true))
      (testing "needs none while an open right sidebar takes its room"
        (doseq [[window open? width] [[1360 false 320] [1360 true 0] [1600 true 0] [1650 true 320]]]
          (with-redefs [right-sidebar/open?  (constantly open?)
                        right-sidebar/width  (constantly 32)
                        screen/matches?      #(<= (js/parseInt (second (re-find #"min-width: (\d+)px" %))) window)]
            (is (= width (comments/rail-width)) (str window " " open?)))))
      (testing "needs none while conversations are hidden"
        (comments/toggle!)
        (is (= 0 (comments/rail-width)))
        (comments/toggle!))
      (testing "needs none when this Athens has no comments"
        (swap! rf-db/app-db session/parts-changed {:comments false})
        (is (= 0 (comments/rail-width)))
        (swap! rf-db/app-db session/parts-changed {:comments true}))
      (testing "needs none on the list of all pages or the graph"
        (doseq [[page width] {:pages 0, :graph 0, :page 320, :home 320}]
          (swap! rf-db/app-db assoc :current-route {:data {:name page}})
          (is (= width (comments/rail-width)) (name page)))
        (swap! rf-db/app-db assoc :current-route {:data {:name :page}}))
      (testing "follows in a view"
        (let [seen (atom [])
              view (r/track! #(swap! seen conj (comments/rail-width)))]
          (reset! wide false)
          (r/flush)
          (reset! wide true)
          (r/flush)
          (is (= [320 0 320] @seen))
          (r/dispose! view)))
      (testing "has the panel while there is one, and the block while there is none"
        (let [rail (.createElement js/document "div")]
          (set! (.-className rail) "comments-rail")
          (.appendChild js/document.body rail)
          (try
            (on-screen
              [panel-of note]
              (fn [container]
                (compose! note)
                (is (= [0 1] [(count (panels container)) (count (panels rail))]))
                (reset! wide false)
                (act! (constantly nil))
                (is (= [1 0] [(count (panels container)) (count (panels rail))]))))
            (finally
              (.remove rail))))))))
