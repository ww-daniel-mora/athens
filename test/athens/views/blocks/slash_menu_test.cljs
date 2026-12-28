(ns athens.views.blocks.slash-menu-test
  "What the commands of the slash menu write."
  (:require
    [athens.events.inline-search          :as inline-search.events]
    [athens.features.rewriting.core       :as rewriting]
    [athens.views.blocks.slash-commands   :as slash-commands]
    [athens.views.blocks.textarea-keydown :as textarea-keydown]
    [cljs.test                            :refer-macros [deftest is testing]]
    [re-frame.core                        :as rf]
    [re-frame.db                          :as rf-db]))


(deftest the-me-command
  (let [[[title _ write]] (textarea-keydown/filter-slash-options
                            {:auth/current-user {:user/display-name "Ada"}} "me (")]
    (is (= "Me (Ada)" title))
    (is (= "[[@Ada]]" (write)) "links to the page of the person, as a mention does")))


(def ^:private commands @#'slash-commands/commands)


(deftest what-a-picked-command-gets
  (let [before    @commands
        app       @rf-db/app-db
        got       (atom nil)
        text      (atom "buy milk /pi")
        textarea  (js/document.createElement "textarea")]
    (js/document.body.appendChild textarea)
    (try
      (set! (.-value textarea) @text)
      (.focus textarea)
      (.setSelectionRange textarea 12 12)
      (slash-commands/add-command! {:id      ::pick
                                    :entries (fn [_] [{:caption "Pick" :icon :i}])
                                    :run!    (fn [context _] (reset! got context))})
      (rf/dispatch-sync [::inline-search.events/set-state! "u1" {:type :slash :start 10}])
      (textarea-keydown/complete! "u1"
                                  {:read-value text :update-fn #(reset! text %)}
                                  textarea
                                  (first (textarea-keydown/filter-slash-options {} "Pick")))
      (is (= {:uid "u1" :text "buy milk " :before "buy milk "} @got)
          "the text without what was typed for the menu")
      (finally
        (.remove textarea)
        (reset! commands before)
        (reset! rf-db/app-db app)))))


(def ^:private all-on
  {:auth/text-cleanup-enabled? true})


(defn- from-attachment
  "The entries from Attachment on, as far as the editor and rewriting go."
  [app]
  (->> (textarea-keydown/slash-options app)
       (drop-while #(not= "Attachment" (first %)))
       (take 3)
       (map first)))


(defn- pick!
  [app caption]
  (let [[_ _ expansion] (some #(when (= caption (first %)) %) (textarea-keydown/slash-options app))]
    (slash-commands/run-command! expansion {:uid "u1" :text "buy milk "} caption)))


(deftest the-entries-of-rewriting
  (testing "come after Attachment"
    (is (= ["Attachment" "Clean up" "Summarize"] (from-attachment all-on))))
  (testing "are not there without a server that can"
    (is (= ["Attachment"] (take 1 (from-attachment {}))))
    (is (not-any? #{"Clean up" "Summarize"} (from-attachment {}))))
  (testing "do what they say"
    (let [done (atom [])]
      (with-redefs [rewriting/clean-up!  #(swap! done conj [:clean-up %])
                    rewriting/summarize! #(swap! done conj [:summarize %])]
        (pick! all-on "Clean up")
        (pick! all-on "Summarize"))
      (is (= [[:clean-up "u1"] [:summarize "u1"]] @done)))))
