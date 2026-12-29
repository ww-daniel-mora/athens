(ns athens.views.daily-notes-buttons-test
  "The buttons that open the daily notes give `pages/open-days!` the uid of the address."
  (:require
    [athens.features.pages.core    :as pages]
    [athens.views.menu-parts       :as menu-parts]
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


(deftest the-daily-notes-button
  (doseq [shape [:row :line :bar]]
    (testing (str "opens the notes at the day of the address, as a " (name shape))
      (is (= [["01-05-2026"]]
             (pressed #(let [[view & args]       (menu-parts/part {} :days shape)
                             [_ _button {:keys [onClick]}] (apply view args)]
                         (onClick nil))))))))
