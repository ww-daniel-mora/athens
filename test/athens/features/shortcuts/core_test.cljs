(ns athens.features.shortcuts.core-test
  "The contract of the shortcuts. A row of `pressed` has 16 places, one for each
  set of held modifiers. The four groups are nothing, Ctrl, Meta, and Ctrl with
  Meta. The four places of a group are nothing, Shift, Alt, and Shift with Alt."
  (:require
    [athens.features.shortcuts.core :as shortcuts]
    [athens.util :as util]
    [cljs.test :refer [deftest is testing]]
    [clojure.string :as string])
  (:import
    (goog.events
      KeyCodes)))


(def ^:private listed
  "Each shortcut as `[id name keys group]`, in order."
  [[:search "Toggle Search" "mod+k" "App"]
   [:ask "Toggle Ask" "mod+shift+k" "App"]
   [:left-sidebar "Toggle Left Sidebar" "mod+\\" "App"]
   [:right-sidebar "Toggle Right Sidebar" "mod+shift+\\" "App"]
   [:text-bigger "Increase Text Size" "mod+plus" "App"]
   [:text-smaller "Decrease Text Size" "mod+minus" "App"]
   [:text-reset "Reset Text Size" "mod+0" "App"]
   [:settings "Open Settings" "mod+comma" "App"]
   [:theme "Toggle Theme" "alt+t" "App"]
   [:slash-menu "Autocomplete Menu" "/" "Input"]
   [:indent "Indent selected block" "tab" "Input"]
   [:unindent "Unindent selected block" "shift+tab" "Input"]
   [:undo "Undo" "mod+z" "Input"]
   [:redo "Redo" "mod+shift+z" "Input"]
   [:copy "Copy" "mod+c" "Input"]
   [:paste "Paste" "mod+v" "Input"]
   [:paste-plain "Paste without formatting" "mod+shift+v" "Input"]
   [:checkbox "Convert to checkbox" "mod+enter" "Input"]
   [:dictate "Dictate" "alt+m" "Input"]
   [:comment "Comment on block" "mod+alt+m" "Input"]
   [:zoom-in "Zoom into current block" "mod+o" "Navigation"]
   [:zoom-out "Zoom out of current block" "mod+alt+o" "Navigation"]
   [:open-link "Open page or block link" "mod+o" "Navigation"]
   [:fold "Fold block" "mod+up" "Navigation"]
   [:unfold "Unfold block" "mod+down" "Navigation"]
   [:daily-notes "Open Daily Notes" "alt+d" "Navigation"]
   [:graph "Open Map" "alt+g" "Navigation"]
   [:all-pages "Open All Pages" "alt+a" "Navigation"]
   [:select-previous "Select previous block" "shift+up" "Selection"]
   [:select-next "Select next block" "shift+down" "Selection"]
   [:select-all "Select all blocks" "mod+a" "Selection"]
   [:bold "Bold" "mod+b" "Formatting"]
   [:italic "Italics" "mod+i" "Formatting"]
   [:strikethrough "Strikethrough" "mod+y" "Formatting"]
   [:highlight "Highlight" "mod+h" "Formatting"]
   [:open-in-sidebar "Open Node in Sidebar" "shift+click" "Map"]
   [:move-node "Move Node" "click+drag" "Map"]
   [:zoom-graph "Zoom in/out" "scroll up/down" "Map"]
   [:underline "Underline" "mod+u" nil]
   [:back "Back" "alt+left" nil]
   [:forward "Forward" "alt+right" nil]
   [:developer-tools "Toggle developer tools" "mod+t" nil]])


(def ^:private never-pressed
  #{:text-bigger :text-smaller :text-reset :slash-menu :copy :paste :paste-plain
    :zoom-in :open-in-sidebar :move-node :zoom-graph})


(deftest the-list
  (testing "holds every shortcut with its name, keys and group, in the order of the help"
    (doseq [os [:windows :linux]]
      (with-redefs [util/get-os (fn [] os)]
        (is (= listed (mapv (juxt :id :name :keys :group) (shortcuts/shortcuts))) os))))
  (testing "has the keys for back and forward that a Mac has"
    (with-redefs [util/get-os (fn [] :mac)]
      (is (= {:back "mod+left" :forward "mod+right"}
             (into {} (comp (filter (comp #{:back :forward} :id)) (map (juxt :id :keys))) (shortcuts/shortcuts))))))
  (testing "gives each one its own id"
    (is (apply distinct? (map :id (shortcuts/shortcuts))))))


(def ^:private modifiers
  (vec (for [meta? [false true]
             ctrl? [false true]
             alt?  [false true]
             shift [false true]]
         {:meta meta? :ctrl ctrl? :alt alt? :shift shift})))


(def ^:private legend
  {\. nil, \S :search, \Q :ask, \L :left-sidebar, \R :right-sidebar, \G :settings, \H :theme, \X :developer-tools
   \U :undo, \r :redo, \C :comment, \m :dictate, \o :open-link, \z :zoom-out, \D :daily-notes, \V :graph, \A :all-pages
   \E :select-all, \b :bold, \i :italic, \y :strikethrough, \u :underline, \h :highlight
   \< :back, \> :forward, \k :checkbox, \T :indent, \t :unindent
   \p :select-previous, \n :select-next, \f :fold, \d :unfold})


(def ^:private table
  "Each key as `[name key-code on-a-Mac elsewhere]`."
  [["K" KeyCodes.K ".... .... SQSQ SQSQ" ".... SQSQ .... SQSQ"]
   ["backslash" KeyCodes.BACKSLASH ".... .... LRLR LRLR" ".... LRLR .... LRLR"]
   ["comma" KeyCodes.COMMA ".... .... GGGG GGGG" ".... GGGG .... GGGG"]
   ["Z" KeyCodes.Z ".... .... UrUr UrUr" ".... UrUr .... UrUr"]
   ["M" KeyCodes.M "..mm ..mm ..CC ..CC" "..mm ..CC ..mm ..CC"]
   ["O" KeyCodes.O ".... .... oozz oozz" ".... oozz .... oozz"]
   ["T" KeyCodes.T "..HH ..HH XXXX XXXX" "..HH XXXX ..HH XXXX"]
   ["D" KeyCodes.D "..DD ..DD .... ...." "..DD .... ..DD ...."]
   ["G" KeyCodes.G "..VV ..VV .... ...." "..VV .... ..VV ...."]
   ["A" KeyCodes.A "..AA ..AA EEEE EEEE" "..AA EEEE ..AA EEEE"]
   ["B" KeyCodes.B ".... .... bbbb bbbb" ".... bbbb .... bbbb"]
   ["I" KeyCodes.I ".... .... iiii iiii" ".... iiii .... iiii"]
   ["Y" KeyCodes.Y ".... .... yyyy yyyy" ".... yyyy .... yyyy"]
   ["U" KeyCodes.U ".... .... uuuu uuuu" ".... uuuu .... uuuu"]
   ["H" KeyCodes.H ".... .... hhhh hhhh" ".... hhhh .... hhhh"]
   ["enter" KeyCodes.ENTER ".... .... k.k. k.k." ".... k.k. .... k.k."]
   ["tab" KeyCodes.TAB "TtTt TtTt TtTt TtTt" "TtTt TtTt TtTt TtTt"]
   ["up" KeyCodes.UP ".p.p .p.p fpfp fpfp" ".p.p fpfp .p.p fpfp"]
   ["down" KeyCodes.DOWN ".n.n .n.n dndn dndn" ".n.n dndn .n.n dndn"]
   ["left" KeyCodes.LEFT ".... .... <<<< <<<<" "..<< ..<< ..<< ..<<"]
   ["right" KeyCodes.RIGHT ".... .... >>>> >>>>" "..>> ..>> ..>> ..>>"]])


(defn- every-press
  "The id of each key code with each set of modifiers."
  []
  (for [key-code (range 256)
        held     modifiers]
    (shortcuts/pressed (assoc held :key-code key-code))))


(deftest a-key-press
  (testing "is the shortcut of its key and modifiers, on a Mac and elsewhere"
    (doseq [os                                  [:mac :windows :linux]
            [key-name key-code on-mac elsewhere] table]
      (with-redefs [util/get-os (fn [] os)]
        (doseq [[held letter] (map vector modifiers (remove #{\space} (if (= :mac os) on-mac elsewhere)))]
          (is (= (legend letter) (shortcuts/pressed (assoc held :key-code key-code)))
              (str os " " key-name " " (pr-str held)))))))
  (testing "is nothing for a key without a shortcut"
    (let [known (set (map second table))]
      (doseq [os [:mac :windows :linux]]
        (with-redefs [util/get-os (fn [] os)]
          (doseq [key-code (remove known (range 256))
                  held     modifiers]
            (is (nil? (shortcuts/pressed (assoc held :key-code key-code)))
                (str os " " key-code " " (pr-str held))))))))
  (testing "is one that the list holds, and never one that Athens does not read from a key"
    (doseq [os [:mac :windows :linux]]
      (with-redefs [util/get-os (fn [] os)]
        (is (= (remove never-pressed (map first listed))
               (filter (set (every-press)) (map first listed))))
        (is (every? (fn [id] (or (nil? id) (some #{id} (map first listed)))) (every-press))))))
  (testing "is found by the key code, not by the letter that the key writes"
    (with-redefs [util/get-os (fn [] :mac)]
      ;; Alt with A writes å on a Mac.
      (is (= :all-pages (shortcuts/pressed {:key "å" :key-code KeyCodes.A :alt true})))
      (is (nil? (shortcuts/pressed {:key "a" :key-code KeyCodes.Q :alt true})))
      (doseq [letter ["/" "k" "c" "v" "0" "Tab" "Enter" "ArrowUp"]
              held   modifiers]
        (is (nil? (shortcuts/pressed (assoc held :key letter :key-code KeyCodes.Q))) letter)))))


(def ^:private key-codes
  {"k" KeyCodes.K, "\\" KeyCodes.BACKSLASH, "comma" KeyCodes.COMMA, "t" KeyCodes.T, "tab" KeyCodes.TAB
   "z" KeyCodes.Z, "enter" KeyCodes.ENTER, "m" KeyCodes.M, "o" KeyCodes.O, "up" KeyCodes.UP
   "down" KeyCodes.DOWN, "d" KeyCodes.D, "g" KeyCodes.G, "a" KeyCodes.A, "b" KeyCodes.B
   "i" KeyCodes.I, "y" KeyCodes.Y, "h" KeyCodes.H, "u" KeyCodes.U, "left" KeyCodes.LEFT
   "right" KeyCodes.RIGHT})


(deftest the-keys-of-the-list
  (testing "are the press that `pressed` answers with that shortcut"
    (doseq [{:keys [id] text :keys} (shortcuts/shortcuts)
            :when (not (never-pressed id))]
      (let [parts (string/split text #"\+")
            held  (set (butlast parts))]
        (is (= id (shortcuts/pressed {:key-code (key-codes (last parts))
                                      :shift    (contains? held "shift")
                                      :alt      (contains? held "alt")
                                      :ctrl     (contains? held "mod")
                                      :meta     false}))
            text)))))
