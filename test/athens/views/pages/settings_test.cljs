(ns athens.views.pages.settings-test
  "Which sections Settings has for whom, and which one shows."
  (:require
    [athens.card-stage                       :as stage]
    [athens.features.graphs.core             :as graphs]
    [athens.features.install.core            :as install]
    [athens.lib.saving.core                  :as saving]
    [athens.views.pages.settings             :as settings]
    [cljs.test                               :refer-macros [async deftest is testing]]
    [re-frame.core                           :as rf]
    [re-frame.db                             :as rf-db]))


(def ^:private cards
  (into {}
        (map (fn [k] [k (fn [] [:p (str "card " (name k))])]))
        [:profile :tokens :agents :graph :people :members :graphs :parts :status]))


(def ^:private book
  {:uid "k7m2" :name "Book Club" :color :red :here? true})


(defn- sections
  []
  (mapv #(.getAttribute % "data-section") (stage/all js/document.body "[data-section]")))


(defn- shown
  "The heading and the cards of the section that shows."
  []
  (mapv stage/text (stage/all js/document.body "h3, section p")))


(defn- with-graph
  "Runs `f` with this graph open, until the promise that it returns is done."
  [graph f]
  (let [here graphs/here]
    (set! graphs/here (constantly graph))
    (.finally (f) #(set! graphs/here here))))


(defn- open-settings
  [db graph done f]
  (stage/stage
    (assoc db :settings/open? true) [] done
    (fn []
      (with-graph graph #(stage/drawn [settings/page cards] f)))))


(deftest the-sections-of-an-admin
  (async done
         (open-settings (stage/signed-in) book done
                        (fn [_]
                          (testing "are yours, those of the device, of the graph and of the server"
                            (is (= ["profile" "agents" "look" "notifications" "device" "graph" "people" "accounts" "graphs" "features" "status"]
                                   (sections))))
                          (testing "start with your profile"
                            (is (= ["Profile" "About you, in every graph. Changes are saved at once." "card profile"] (shown))))
                          (rf/dispatch [:settings/open :agents])
                          (-> (stage/tick)
                              (.then (fn []
                                       (testing "can have two cards"
                                         (is (= ["AI agents" "About you, in every graph. Changes are saved at once." "card agents" "card tokens"]
                                                (filterv #(not (re-find #"token that" %)) (shown)))))
                                       (rf/dispatch [:settings/open :people])
                                       (stage/tick)))
                              (.then #(testing "say the name of the graph, and nothing of changes to who is no owner"
                                        (is (= ["People" "For everyone in Book Club." "card people"] (shown))))))))))


(deftest the-sections-of-a-member
  (async done
         (open-settings (assoc (stage/signed-in (assoc stage/ada :user/role :member) {}) :settings/section :status) nil done
                        (fn [_]
                          (testing "have none of the server, and without a graph none of a graph"
                            (is (= ["profile" "agents" "look" "notifications" "device"] (sections))))
                          (testing "start with the first when the last one is gone"
                            (is (= "Profile" (first (shown)))))
                          (stage/tick)))))


(deftest opening-settings
  (async done
         (stage/stage
           (stage/signed-in) [] done
           (fn []
             (let [state #(select-keys @rf-db/app-db [:settings/open? :settings/section :settings/listed?])]
               (rf/dispatch [:settings/open :people])
               (-> (stage/tick)
                   (.then (fn []
                            (testing "at a section shows it, also where there is room for one thing only"
                              (is (= {:settings/open? true :settings/section :people :settings/listed? false} (state))))
                            (rf/dispatch [:settings/toggle-open])
                            (rf/dispatch [:settings/toggle-open])
                            (stage/tick)))
                   (.then #(testing "again has the section of the last time, behind the list"
                             (is (= {:settings/open? true :settings/section :people :settings/listed? true} (state)))))))))))


(defn- status
  "What stands beside the title of the section. The list has a status of its own before it."
  []
  (stage/text (last (stage/all js/document.body "[role=dialog] [role=status]"))))


(rf/reg-event-db ::done (fn [db _] db))


(rf/reg-event-fx
  ::change
  (fn [{:keys [db]} _]
    (saving/save db {:method :patch :path "/thing" :on-success [::done] :on-failure [::done]})))


(deftest what-became-of-a-change
  (async done
         (open-settings (assoc (stage/signed-in) :settings/section :features) nil done
                        (fn [_]
                          (rf/dispatch [::change])
                          (-> (stage/tick)
                              (.then (fn []
                                       (testing "is that it is on its way"
                                         (is (= "Saving…" (status))))
                                       (stage/answer! "/thing" {})))
                              (.then (fn []
                                       (testing "and then saved"
                                         (is (= "Saved" (status))))
                                       (rf/dispatch [:settings/open :look])
                                       (stage/tick)))
                              (.then #(testing "and is not said of another section"
                                        (is (= "" (status))))))))))


(deftest the-device
  (async done
         (open-settings (assoc (stage/signed-in) :settings/section :device) nil done
                        (fn [_]
                          (testing "offers to install Athens only while the browser does"
                            (is (= "Reset" (first (shown)))))
                          (let [offered? install/offered?]
                            (set! install/offered? (constantly true))
                            (rf/dispatch [:settings/open :look])
                            (-> (stage/tick)
                                (.then (fn []
                                         (rf/dispatch [:settings/open :device])
                                         (stage/tick)))
                                (.then #(is (= ["Install and reset" "Install" "Reset this device"]
                                               (into [(first (shown))]
                                                     (map stage/text) (stage/all js/document.body "section button")))))
                                (.finally #(set! install/offered? offered?))))))))
