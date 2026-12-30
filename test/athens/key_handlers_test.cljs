(ns athens.key-handlers-test
  "What the key handler of the window does with a key press, for each set of
  modifiers, on a Mac and elsewhere. See
  `athens.key-table`."
  (:require
    [athens.common-db :as common-db]
    [athens.common.utils :as common.utils]
    [athens.features.comments.core :as comments]
    [athens.features.editor.core :as editor]
    [athens.features.graph.core :as graph]
    [athens.features.pages.core :as pages]
    [athens.features.right-sidebar.core :as right-sidebar]
    [athens.key-table :refer [check event log never note!]]
    [athens.listeners :as listeners]
    [athens.router :as router]
    [athens.subs :as subs]
    [athens.util :as util]
    [cljs.test   :refer [deftest is testing]]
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
                    editor/move!                          (fn
                                                            ([how] (note! how))
                                                            ([how _] (note! how)))
                    subs/editing-uid-value                (fn [_] editing-uid)
                    router/current-route-uid-compat-value (fn [_] "w")
                    router/current-route-uid-value        (fn [_] "w")
                    router/navigate                       (fn [page] (note! [:navigate page]))
                    router/navigate-uid                   (fn
                                                            ([uid] (note! [:navigate-uid uid]))
                                                            ([uid _] (note! [:navigate-uid uid])))
                    pages/open-days!                      (fn
                                                            ([] (note! :wrong-today))
                                                            ([uid] (note! (if (= "w" uid) :daily-notes [:wrong-day uid]))))
                    right-sidebar/toggle!                 (fn [] (note! :right-sidebar))
                    comments/enabled?                     (fn [] true)
                    comments/compose!                     (fn [uid] (note! [:compose uid]))
                    common-db/get-parent-eid              (fn [_ _] [:block/uid "parent"])
                    common.utils/gen-block-uid            (fn [] "n")
                    graph/path                            (fn [_] [{:block/uid "parent"}])
                    graph/block                           (fn [_] {:block/children [{:block/uid "c"}]})]
        (f))
      (finally
        (set! (.-back js/window.history) back)
        (set! (.-forward js/window.history) fwd)
        (reset! rf-db/app-db db)))))


(defn- window-press!
  [key-code held]
  (listeners/key-down! (event key-code held nil)))


(deftest the-window
  (testing "while a block is edited"
    (check watched "e" window-press!
           [["M" KeyCodes.M ".... .... ..CC ..CC" ".... ..CC .... ..CC"]
            ["K" KeyCodes.K ".... .... S.S. S.S." ".... S.S. .... S.S."]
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
    (check watched nil window-press!
           [["M" KeyCodes.M never never]
            ["K" KeyCodes.K ".... .... S.S. S.S." ".... S.S. .... S.S."]
            ["left" KeyCodes.LEFT ".... .... <<<< <<<<" "..<< ..<< ..<< ..<<"]
            ["right" KeyCodes.RIGHT ".... .... >>>> >>>>" "..>> ..>> ..>> ..>>"]
            ["up" KeyCodes.UP "^^^^ ^^^^ ^^^^ ^^^^" "^^^^ ^^^^ ^^^^ ^^^^"]
            ["down" KeyCodes.DOWN "vvvv vvvv vvvv vvvv" "vvvv vvvv vvvv vvvv"]])))


(deftest a-letter-that-alt-gr-writes
  (testing "is no shortcut, though Windows says that Ctrl and Alt are down"
    (doseq [[alt-gr? log'] [[true []] [false [:prevent :undo]]]]
      (watched :windows nil
               (fn []
                 (reset! log [])
                 (listeners/key-down! (doto (event KeyCodes.Z {:ctrl true :alt true} nil)
                                        (as-> e (set! (.-getModifierState e) #(and alt-gr? (= "AltGraph" %))))))
                 (is (= log' @log)))))))
