(ns athens.views.daily-notes-buttons-test
  "The buttons that open the daily notes give `pages/open-days!` the uid of the address."
  (:require
    [athens.features.pages.core    :as pages]
    [athens.views.app-toolbar      :as app-toolbar]
    [athens.views.left-sidebar.core :as left-sidebar]
    [cljs.test                     :refer-macros [deftest is testing]]
    [re-frame.core                 :as rf]
    [re-frame.db                   :as rf-db]))


(defn- pressed
  "The arguments that `open-days!` gets when `press` is called on a page of the address
  `01-05-2026`."
  [press]
  (let [before @rf-db/app-db
        given  (atom [])]
    (try
      (reset! rf-db/app-db {:current-route {:data {:name :page} :path-params {:id "01-05-2026"}}})
      (rf/clear-subscription-cache!)
      (with-redefs [pages/open-days! (fn
                                       ([] (swap! given conj []))
                                       ([uid] (swap! given conj [uid])))]
        (press))
      @given
      (finally
        (reset! rf-db/app-db before)
        (rf/clear-subscription-cache!)))))


(defn- button
  "The function that the button with this label in `hiccup` calls."
  [hiccup label]
  (some (fn [node]
          (when (and (vector? node) (some #{label} node))
            (last node)))
        (tree-seq sequential? seq hiccup)))


(deftest the-daily-notes-button-of-the-toolbar
  (testing "opens the notes at the day of the address"
    (is (= [["01-05-2026"]]
           (pressed #(let [[_ _ props] (app-toolbar/app-toolbar {:notification-popover (fn [] nil)})]
                       ((:onPressDailyNotes props) nil)))))))


(deftest the-daily-notes-button-of-the-left-sidebar
  (testing "opens the notes at the day of the address"
    (is (= [["01-05-2026"]]
           (pressed #((button (left-sidebar/left-sidebar) "Daily Notes") nil))))))
