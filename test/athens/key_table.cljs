(ns athens.key-table
  "Presses keys with each set of modifiers, for the tests of the key handlers.

  A row has 16 places, one for each set of held modifiers. The four groups are
  nothing, Ctrl, Meta, and Ctrl with Meta. The four places of a group are
  nothing, Shift, Alt, and Shift with Alt. A letter names what the handler does,
  and a dot means that it does nothing."
  (:require
    [cljs.test :refer [is]]))


(def legend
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
   \E [[:selection/set-items ["c"]]]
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
   \s [[:selection/add-item "b1" :first]]
   \d [[:selection/add-item "b1" :last]]
   \f [:prevent [:block/open {:block-uid "b1" :open? false}]]
   \g [:prevent [:block/open {:block-uid "b1" :open? true}]]})


(def ^:private modifiers
  (vec (for [meta? [false true]
             ctrl? [false true]
             alt?  [false true]
             shift [false true]]
         {:meta meta? :ctrl ctrl? :alt alt? :shift shift})))


(def log (atom []))


(defn note!
  [x]
  (swap! log conj x))


(defn event
  [key-code {:keys [shift alt ctrl] meta? :meta} target]
  (let [event #js {:key              "x"
                   :keyCode          key-code
                   :shiftKey         shift
                   :altKey           alt
                   :ctrlKey          ctrl
                   :metaKey          meta?
                   :target           target
                   :getModifierState (constantly false)
                   :preventDefault   #(note! :prevent)
                   :stopPropagation  (fn [])}]
    (set! (.-getBrowserEvent event) (constantly event))
    event))


(defn- done
  [press!]
  (reset! log [])
  (press!)
  @log)


(defn check
  "`watched` calls what it gets while the handlers only note their calls. Each of `rows` is a key, its name, the row on a Mac and the row elsewhere."
  [watched editing-uid press! rows]
  (doseq [os                                  [:mac :windows :linux]
          [key-name key-code on-mac elsewhere] rows]
    (let [row (remove #{\space} (if (= :mac os) on-mac elsewhere))]
      (watched os editing-uid
               (fn []
                 (doseq [[held letter] (map vector modifiers row)]
                   (is (= (legend letter) (done #(press! key-code held)))
                       (str os " " key-name " " (pr-str held)))))))))


(def never ".... .... .... ....")
