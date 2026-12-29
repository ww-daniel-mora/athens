(ns athens.features.editor.impl.slash-menu-test
  "What the commands of the slash menu write."
  (:require
    [athens.features.editor.impl.inline-search-events :as inline-search.events]
    [athens.features.editor.impl.keydown              :as textarea-keydown]
    [athens.features.editor.impl.slash-commands       :as slash-commands]
    [athens.features.session.core                     :as session]
    [cljs.test                            :refer-macros [deftest is]]
    [re-frame.core                                    :as rf]
    [re-frame.db                                      :as rf-db]))


(deftest the-me-command
  (let [[[title _ write]] (textarea-keydown/filter-slash-options
                            (session/account-changed {} {:user/display-name "Ada"}) "me (")]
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
      (is (= {:uid "u1" :text "buy milk "} @got)
          "the text without what was typed for the menu")
      (finally
        (.remove textarea)
        (reset! commands before)
        (reset! rf-db/app-db app)))))
