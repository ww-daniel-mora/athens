(ns athens.key-handlers-test
  "What the key handler of the window and the one of a block do with a key press,
  for each set of modifiers, on a Mac and elsewhere.

  A row has 16 places, one for each set of held modifiers. The four groups are
  nothing, Ctrl, Meta, and Ctrl with Meta. The four places of a group are
  nothing, Shift, Alt, and Shift with Alt. A letter names what the handler does,
  and a dot means that it does nothing."
  (:require
    [athens.common-db :as common-db]
    [athens.common.utils :as common.utils]
    [athens.editing :as editing]
    [athens.features.comments.core :as comments]
    [athens.features.graph.core :as graph]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.listeners :as listeners]
    [athens.router :as router]
    [athens.subs :as subs]
    [athens.util :as util]
    [athens.views.blocks.textarea-keydown :as textarea-keydown]
    [cljs.test :refer [deftest is testing]]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db])
  (:import
    (goog.events
      KeyCodes)))


(def ^:private legend
  {\. []
   ;; The window.
   \C [:prevent [:compose "e"]]
   \S [[:athena/toggle] :prevent]
   \U [:prevent :undo]
   \R [:prevent [:redo]]
   \P [:prevent]
   \Z [:prevent [:navigate-uid "parent"]]
   \L [[:left-sidebar/toggle]]
   \r [:right-sidebar]
   \G [[:navigate :settings]]
   \X [:10x]
   \H [[:theme/toggle]]
   \D [:daily-notes :prevent]
   \V [[:navigate :graph]]
   \A [[:navigate :pages]]
   \< [:back]
   \> [:forward]
   \^ [[:editing/last-child "w"]]
   \v [[:editing/first-child "w"]]
   ;; A block.
   \E [[:athens.events.selection/set-items ["c"]]]
   \b [:prevent [:insert "****"]]
   \i [:prevent [:insert "**"]]
   \y [:prevent [:insert "~~~~"]]
   \u [:prevent [:insert "----"]]
   \h [:prevent [:insert "^^^^"]]
   \o [:prevent :save [:navigate-uid "b1"]]
   \p [:prevent :save [:navigate-uid "parent"]]
   \e [:prevent :enter]
   \n [:prevent [:insert "\n"]]
   \c [:prevent :cmd-enter]
   \t [:prevent [:insert "{{[[TODO]]}} "]]
   \T [:prevent [:tab false]]
   \W [:prevent [:tab true]]
   \k [:prevent [:up "b1" :end]]
   \j [:prevent [:down "b1" :end]]
   \x [:prevent [:down "b1" 0]]
   \s [[:athens.events.selection/add-item "b1" :first]]
   \d [[:athens.events.selection/add-item "b1" :last]]
   \f [:prevent [:block/open {:block-uid "b1" :open? false}]]
   \g [:prevent [:block/open {:block-uid "b1" :open? true}]]})


(def ^:private modifiers
  (vec (for [meta? [false true]
             ctrl? [false true]
             alt?  [false true]
             shift [false true]]
         {:meta meta? :ctrl ctrl? :alt alt? :shift shift})))


(def ^:private log (atom []))


(defn- note!
  [x]
  (swap! log conj x))


(defn- event
  [key-code {:keys [shift alt ctrl] meta? :meta} target]
  #js {:key             "x"
       :keyCode         key-code
       :shiftKey        shift
       :altKey          alt
       :ctrlKey         ctrl
       :metaKey         meta?
       :target          target
       :preventDefault  #(note! :prevent)
       :stopPropagation (fn [])})


(defn- watched
  "Calls `f` while everything that a key handler reaches for only notes its call."
  [os editing-uid f]
  (let [db   @rf-db/app-db
        back (.-back js/window.history)
        fwd  (.-forward js/window.history)]
    (reset! rf-db/app-db {})
    (set! (.-back js/window.history) #(note! :back))
    (set! (.-forward js/window.history) #(note! :forward))
    (try
      (with-redefs [util/get-os                           (fn [] os)
                    util/toggle-10x                       (fn [] (note! :10x))
                    rf/dispatch                           (fn [v] (note! v))
                    editing/undo!                         (fn [] (note! :undo))
                    subs/editing-uid-value                (fn [_] editing-uid)
                    router/current-route-uid-compat-value (fn [_] "w")
                    router/current-route-uid-value        (fn [_] "w")
                    router/navigate                       (fn [page] (note! [:navigate page]))
                    router/navigate-uid                   (fn
                                                            ([uid] (note! [:navigate-uid uid]))
                                                            ([uid _] (note! [:navigate-uid uid])))
                    router/nav-daily-notes                (fn [] (note! :daily-notes))
                    right-sidebar/toggle!                 (fn [] (note! :right-sidebar))
                    comments/enabled?                     (fn [] true)
                    comments/compose!                     (fn [uid] (note! [:compose uid]))
                    common-db/get-parent-eid              (fn [_ _] [:block/uid "parent"])
                    common.utils/gen-block-uid            (fn [] "n")
                    graph/path                            (fn [_] [{:block/uid "parent"}])
                    graph/block                           (fn [_] {:block/children [{:block/uid "c"}]})
                    textarea-keydown/replace-selection-with (fn [s] (note! [:insert s]))]
        (f))
      (finally
        (set! (.-back js/window.history) back)
        (set! (.-forward js/window.history) fwd)
        (reset! rf-db/app-db db)))))


(defn- done
  [press!]
  (reset! log [])
  (press!)
  @log)


(defn- check
  "Each of `rows` is a key, its name, the row on a Mac and the row elsewhere."
  [editing-uid press! rows]
  (doseq [os                                  [:mac :windows :linux]
          [key-name key-code on-mac elsewhere] rows]
    (let [row (remove #{\space} (if (= :mac os) on-mac elsewhere))]
      (watched os editing-uid
               (fn []
                 (doseq [[held letter] (map vector modifiers row)]
                   (is (= (legend letter) (done #(press! key-code held)))
                       (str os " " key-name " " (pr-str held)))))))))


(defn- window-press!
  [key-code held]
  (listeners/key-down! (event key-code held nil)))


(def ^:private never ".... .... .... ....")


(deftest the-window
  (testing "while a block is edited"
    (check "e" window-press!
           [["M" KeyCodes.M ".... .... ..CC ..CC" ".... ..CC .... ..CC"]
            ["K" KeyCodes.K ".... .... SSSS SSSS" ".... SSSS .... SSSS"]
            ["Z" KeyCodes.Z ".... .... URUR URUR" ".... URUR .... URUR"]
            ["O" KeyCodes.O ".... .... PPZZ PPZZ" ".... PPZZ .... PPZZ"]
            ["backslash" KeyCodes.BACKSLASH ".... .... LrLr LrLr" ".... LrLr .... LrLr"]
            ["comma" KeyCodes.COMMA ".... .... GGGG GGGG" ".... GGGG .... GGGG"]
            ["T" KeyCodes.T "..HH ..HH XXXX XXXX" "..HH XXXX ..HH XXXX"]
            ["D" KeyCodes.D "..DD ..DD .... ...." "..DD .... ..DD ...."]
            ["G" KeyCodes.G "..VV ..VV .... ...." "..VV .... ..VV ...."]
            ["A" KeyCodes.A "..AA ..AA .... ...." "..AA .... ..AA ...."]
            ["B" KeyCodes.B never never]
            ["I" KeyCodes.I never never]
            ["Y" KeyCodes.Y never never]
            ["U" KeyCodes.U never never]
            ["H" KeyCodes.H never never]
            ["left" KeyCodes.LEFT never never]
            ["right" KeyCodes.RIGHT never never]
            ["up" KeyCodes.UP never never]
            ["down" KeyCodes.DOWN never never]
            ["enter" KeyCodes.ENTER never never]
            ["tab" KeyCodes.TAB never never]]))
  (testing "while nothing is edited"
    (check nil window-press!
           [["M" KeyCodes.M never never]
            ["K" KeyCodes.K ".... .... SSSS SSSS" ".... SSSS .... SSSS"]
            ["left" KeyCodes.LEFT ".... .... <<<< <<<<" "..<< ..<< ..<< ..<<"]
            ["right" KeyCodes.RIGHT ".... .... >>>> >>>>" "..>> ..>> ..>> ..>>"]
            ["up" KeyCodes.UP "^^^^ ^^^^ ^^^^ ^^^^" "^^^^ ^^^^ ^^^^ ^^^^"]
            ["down" KeyCodes.DOWN "vvvv vvvv vvvv vvvv" "vvvv vvvv vvvv vvvv"]])))


(defn- with-textarea
  "Calls `f` with a focused textarea of a page, that holds `value` with the
  characters from `start` to `end` selected."
  [value start end f]
  (let [page     (js/document.createElement "div")
        textarea (js/document.createElement "textarea")]
    (set! (.-className page) "node-page")
    (.setAttribute page "data-uid" "p")
    (.appendChild page textarea)
    (js/document.body.appendChild page)
    (set! (.-value textarea) value)
    ;; The handler asks on which row the caret is, which needs a row height.
    (set! (.. textarea -style -lineHeight) "20px")
    (set! (.-rows textarea) 1)
    (try
      (f (fn [key-code held state-hooks]
           (.focus textarea)
           (.setSelectionRange textarea start end)
           (textarea-keydown/textarea-key-down (event key-code held textarea) "b1" state-hooks
                                               (atom nil) (atom nil) (atom nil))))
      (finally
        (.remove page)))))


(def ^:private hooks
  {:save-fn           #(note! :save)
   :enter-handler     (fn [_ _] (note! :enter))
   :cmd-enter-handler (fn [_ _] (note! :cmd-enter))
   :tab-handler       (fn [d] (note! [:tab (:shift d)]))})


(defn- check-block
  [value start end state-hooks rows]
  (with-textarea value start end
    (fn [press!]
      (check "b1" #(press! %1 %2 state-hooks) rows))))


(deftest a-block
  (testing "with all of its text selected"
    (check-block "ab" 0 2 hooks
                 [["A" KeyCodes.A ".... .... EEEE EEEE" ".... EEEE .... EEEE"]]))
  (testing "with the caret in its text"
    (check-block "ab" 1 1 hooks
                 [["A" KeyCodes.A never never]
                  ["B" KeyCodes.B ".... .... bbbb bbbb" ".... bbbb .... bbbb"]
                  ["I" KeyCodes.I ".... .... iiii iiii" ".... iiii .... iiii"]
                  ["Y" KeyCodes.Y ".... .... yyyy yyyy" ".... yyyy .... yyyy"]
                  ["U" KeyCodes.U ".... .... uuuu uuuu" ".... uuuu .... uuuu"]
                  ["H" KeyCodes.H ".... .... hhhh hhhh" ".... hhhh .... hhhh"]
                  ["O" KeyCodes.O ".... .... oopp oopp" ".... oopp .... oopp"]
                  ["K" KeyCodes.K never never]
                  ["Z" KeyCodes.Z never never]
                  ["M" KeyCodes.M never never]
                  ["D" KeyCodes.D never never]
                  ["G" KeyCodes.G never never]
                  ["T" KeyCodes.T never never]
                  ["comma" KeyCodes.COMMA never never]
                  ["backslash" KeyCodes.BACKSLASH never never]
                  ["enter" KeyCodes.ENTER "enen enen cncn cncn" "enen cncn enen cncn"]
                  ["tab" KeyCodes.TAB "TWTW TWTW TWTW TWTW" "TWTW TWTW TWTW TWTW"]]))
  (testing "with Enter where no field takes it"
    (check-block "ab" 1 1 (dissoc hooks :cmd-enter-handler)
                 [["enter" KeyCodes.ENTER "enen enen tntn tntn" "enen tntn enen tntn"]]))
  (testing "the arrows in an empty block"
    (check-block "" 0 0 hooks
                 [["up" KeyCodes.UP "ksks ksks fsfs fsfs" "ksks fsfs ksks fsfs"]
                  ["down" KeyCodes.DOWN "jdjd jdjd gdgd gdgd" "jdjd gdgd jdjd gdgd"]
                  ["left" KeyCodes.LEFT "k.k. k.k. .... ...." "k.k. .... k.k. ...."]
                  ["right" KeyCodes.RIGHT "x.x. x.x. .... ...." "x.x. .... x.x. ...."]])))
