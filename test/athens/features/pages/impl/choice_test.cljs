(ns athens.features.pages.impl.choice-test
  "Which component `view` draws for each address, and `panel` for each kind of item."
  (:require
    ["react-dom"                            :refer [flushSync]]
    [athens.features.pages.core             :as pages]
    [athens.features.pages.impl.all-pages   :as all-pages]
    [athens.features.pages.impl.block-page  :as block-page]
    [athens.features.pages.impl.daily-notes :as daily-notes]
    [athens.features.pages.impl.graph       :as graph-view]
    [athens.features.pages.impl.node-page   :as node-page]
    [athens.features.pages.impl.route       :as route]
    [cljs.test                              :refer-macros [deftest is testing]]
    [re-frame.core                          :as rf]
    [re-frame.db                            :as rf-db]
    [reagent.dom.client                     :as rdom]))


(defn- stand-in
  [called]
  (fn [& args]
    [:i (pr-str (into [called] args))]))


(defn- drawn
  "The text that the hiccup of `(f)` draws, with a stand-in for each component of a page. A stand-in
  draws its name and what it was given."
  [f]
  (let [el   (js/document.createElement "div")
        root (rdom/create-root el)]
    (with-redefs [all-pages/page      (stand-in :all-pages)
                  block-page/page     (stand-in :block)
                  daily-notes/page    (stand-in :daily-notes)
                  graph-view/page     (stand-in :graph)
                  node-page/page      (stand-in :node)
                  route/page          (stand-in :page-of-uid)
                  route/page-by-title (stand-in :page-of-title)]
      (try
        (flushSync #(rdom/render root (f)))
        (.-textContent el)
        (finally
          (rdom/unmount root))))))


(defn- drawn-at
  "What `view` draws for the address of the route `route-name`."
  [route-name]
  (let [before @rf-db/app-db]
    (try
      (reset! rf-db/app-db {:current-route {:data {:name route-name}}})
      (rf/clear-subscription-cache!)
      (drawn (constantly [pages/view]))
      (finally
        (reset! rf-db/app-db before)))))


(deftest the-page-of-an-address
  (testing "is the one for that kind of address"
    (is (= "[:all-pages]" (drawn-at :pages)))
    (is (= "[:page-of-uid]" (drawn-at :page)))
    (is (= "[:page-of-title]" (drawn-at :page-by-title)))
    (is (= "[:graph]" (drawn-at :graph)))
    (is (= "[:daily-notes]" (drawn-at :home))))
  (testing "is the daily notes for an address without a page"
    (doseq [route-name [:settings :no-such-route nil]]
      (is (= "[:daily-notes]" (drawn-at route-name)) (str route-name)))))


(deftest a-panel
  (testing "draws a page by its title"
    (is (= "[:node \"Red\" {:size \"sm\"}]" (drawn #(identity (pages/panel :page "page00001" "Red"))))))
  (testing "draws a block by its uid"
    (is (= "[:block \"block0001\" {:size \"sm\"}]" (drawn #(identity (pages/panel :block "block0001" nil))))))
  (testing "draws the graph of a uid"
    (is (= "[:graph \"page00001\"]" (drawn #(identity (pages/panel :graph "page00001" "Red")))))))
