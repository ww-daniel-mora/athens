(ns athens.views.pages.settings-test
  "Which cards Settings has, and in what order."
  (:require
    [athens.card-stage           :as stage]
    [athens.views.pages.settings :as settings]
    [cljs.test                   :refer-macros [async deftest is testing]]))


(defn- card-of
  [title]
  (fn [] [:p title]))


(def ^:private cards
  (into {} (map (fn [k] [k (card-of (name k))])) [:profile :tokens :members :graphs :parts :status]))


(defn- headings
  [el]
  (filterv #{"profile" "tokens" "members" "graphs" "parts" "status" "Graphs" "Browser preferences" "Notifications"}
           (map stage/text (stage/all el "p, h2"))))


(deftest the-cards-of-settings
  (async done
         (stage/stage
           (assoc (stage/signed-in) :settings/open? true) [] done
           (fn []
             (stage/drawn
               [settings/page cards]
               (fn [el]
                 (testing "are yours first, then those of the administration, for an admin"
                   (is (= ["profile" "tokens" "Graphs" "Browser preferences" "Notifications" "members" "graphs" "parts" "status"]
                          (headings el))))
                 (stage/tick)))))))


(deftest the-cards-of-a-member
  (async done
         (stage/stage
           (assoc (stage/signed-in (assoc stage/ada :user/role :member) {}) :settings/open? true) [] done
           (fn []
             (stage/drawn
               [settings/page cards]
               (fn [el]
                 (testing "have none of the administration"
                   (is (= ["profile" "tokens" "Graphs" "Browser preferences" "Notifications"] (headings el)))
                   (is (not (re-find #"Administration" (stage/text el)))))
                 (stage/tick)))))))
