(ns athens.features.editor.impl.keydown-test
  "What the open menu and the file picker do on their own."
  (:require
    [athens.features.editor.impl.inline-search-events :as inline-search.events]
    [athens.features.editor.impl.keydown              :as keydown]
    [athens.features.editor.impl.slash-commands       :as slash-commands]
    [cljs.test                                        :refer-macros [async deftest is testing]]
    [re-frame.core                                    :as rf]
    [re-frame.db                                      :as rf-db]))


(def ^:private commands @#'slash-commands/commands)


(deftest commands-that-come-after-the-menu-opened
  (async done
         (let [before   @commands
               app      @rf-db/app-db
               here     (atom nil)
               loading? (atom true)
               textarea (js/document.createElement "textarea")
               captions #(map first (get-in @rf-db/app-db [:inline-search "u1" :results]))]
           (js/document.body.appendChild textarea)
           (set! (.-value textarea) "/")
           (.focus textarea)
           (.setSelectionRange textarea 1 1)
           (slash-commands/add-command! {:id         ::late
                                         :entries    (fn [_] (when-not @loading? [{:caption "Late one" :icon :i}]))
                                         :run!       (fn [_ _])
                                         :waiting?   (fn [] @loading?)
                                         :when-here! #(reset! here %)})
           (#'keydown/open-menu! {} "u1" :slash textarea)
           (is (not-any? #{"Late one"} (captions)))
           (reset! loading? false)
           (some-> @here (apply []))
           (js/setTimeout (fn []
                            (testing "are shown in it"
                              (is (some #{"Late one"} (captions))))
                            (rf/dispatch-sync [::inline-search.events/close! "u1"])
                            (.remove textarea)
                            (reset! commands before)
                            (reset! rf-db/app-db app)
                            (done))
                          50))))


(deftest the-file-picker
  (testing "uploads the file that is picked, to go where it was asked for"
    (let [input  (atom nil)
          sent   (atom [])
          proto  (.-prototype js/HTMLInputElement)
          click  (.-click proto)
          files  (js/DataTransfer.)
          file   (js/File. #js ["x"] "a.png")]
      (.add (.-items files) file)
      (set! (.-click proto) (fn [] (this-as this (reset! input this))))
      (try
        (keydown/open-attachment-picker! :target 3)
        (finally (set! (.-click proto) click)))
      (set! (.-files @input) (.-files files))
      (with-redefs [rf/dispatch #(swap! sent conj %)]
        (.dispatchEvent @input (js/Event. "change")))
      (is (= [[:upload-attachment file :target 3]] @sent)))))
