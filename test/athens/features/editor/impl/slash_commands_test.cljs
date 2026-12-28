(ns athens.features.editor.impl.slash-commands-test
  (:require
    [athens.features.editor.impl.slash-commands :as slash-commands]
    [cljs.test                          :refer-macros [deftest is testing]]))


(def ^:private built-in
  [["Todo" :t "a" nil nil]
   ["Time" :c "b" nil nil]])


(def ^:private commands @#'slash-commands/commands)


(defn- menu
  [db]
  (keep (fn [[caption _ expansion]]
          (when-not (and (slash-commands/added? expansion)
                         (= "Atlas" caption))
            caption))
        (slash-commands/with-added built-in db)))


(defn- command
  [id captions & {:as more}]
  (merge {:id      id
          :entries (fn [db]
                     (when (:on? db)
                       (for [c captions] {:caption c :icon :i})))
          :run!    (fn [_ _])}
         more))


(deftest the-commands-that-features-add
  (let [before @commands
        waits (atom true)
        later (atom [])
        ran   (atom [])]
    (slash-commands/add-command! (command ::zz ["Zz2" "Bb"]))
    (slash-commands/add-command! (command ::aa ["Yak"]))
    (slash-commands/add-command! (command ::mid ["Query"] :after "Todo"))
    (slash-commands/add-command! (command ::gone ["Gone"] :after "Not there"))
    (slash-commands/add-command! (command ::wait ["Late"]
                                          :waiting? #(deref waits)
                                          :when-here! #(swap! later conj %)
                                          :run! (fn [context caption] (swap! ran conj [context caption]))))
    (try
      (testing "are in the menu when they apply, after their entry or at the end, by id"
        (is (= ["Todo" "Query" "Time" "Yak" "Gone" "Late" "Zz2" "Bb"]
               (remove #{"Atlas" "Zine"} (menu {:on? true}))))
        (is (= ["Todo" "Time"] (remove #{"Atlas" "Zine"} (menu {})))))
      (testing "run with what they get"
        (let [expansion (some (fn [[caption _ expansion]] (when (= "Late" caption) expansion))
                              (slash-commands/with-added built-in {:on? true}))]
          (slash-commands/run-command! expansion {:uid "u"} "Late")
          (is (= [[{:uid "u"} "Late"]] @ran))
          (is (slash-commands/added? expansion))
          (is (not (slash-commands/added? "Late")))
          (is (not (slash-commands/added? [:other 1])))))
      (testing "say when their entries are on their way, and call when they are here"
        (is (slash-commands/waiting?))
        (slash-commands/when-here! :f)
        (is (= [:f] @later))
        (reset! waits false)
        (is (not (slash-commands/waiting?)))
        (slash-commands/when-here! :g)
        (is (= [:f] @later)))
      (finally
        (reset! commands before)))))
