(ns athens.features.editor.impl.key-handlers-test
  "What the key handler of a block does with a key press, for each set of
  modifiers, on a Mac and elsewhere. See
  `athens.key-table`."
  (:require
    [athens.common-db :as common-db]
    [athens.common.utils :as common.utils]
    [athens.features.editor.impl.editing :as editing]
    [athens.features.editor.impl.keydown :as textarea-keydown]
    [athens.features.graph.core :as graph]
    [athens.key-table :refer [check event never note!]]
    [athens.router :as router]
    [athens.subs :as subs]
    [athens.util :as util]
    [cljs.test :refer [deftest testing]]
    [re-frame.core :as rf]
    [re-frame.db :as rf-db])
  (:import
    (goog.events
      KeyCodes)))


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
      (check watched "b1" #(press! %1 %2 state-hooks) rows))))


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
