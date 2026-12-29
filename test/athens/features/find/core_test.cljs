(ns athens.features.find.core-test
  (:require
    [athens.features.find.core :as find]
    [athens.features.session.core :as session]
    [cljs.test                 :refer [async deftest is use-fixtures]]
    [re-frame.core             :as rf]
    [re-frame.db               :as rf-db]))


;; What was asked of the server, in place of asking it.
(defonce ^:private asked (atom []))

(defonce ^:private restore (atom nil))


(use-fixtures :each
  {:before (fn []
             (reset! asked [])
             (reset! restore (rf/make-restore-fn))
             (rf/reg-fx :api #(swap! asked conj %)))
   :after  (fn [] (@restore))})


(defn- soon
  [f]
  (js/setTimeout f 250))


(defn- answer!
  [{:keys [read on-success]} json]
  (rf/dispatch (conj on-success (read json))))


(def ^:private json
  {:uid "c" :string "I agree" :page {:uid "p" :title "Plan"}
   :path [{:uid "a" :string "Go north"} {:uid "t" :string "" :property ":comment/threads"} {:uid "u" :string ""}]})


(deftest finds-blocks-and-says-where-they-are
  (async done
         (let [found (atom nil)]
           (find/blocks! ::me {:text "agree"} {:limit 5 :on-found #(reset! found %)})
           (soon (fn []
                   (is (= [["/blocks" {:text "agree" :limit 5}]] (map (juxt :path :query) @asked)))
                   (answer! (first @asked) {:data [json {:uid "b" :string "x" :page {:uid "p" :title "Plan"} :path []}]})
                   (soon (fn []
                           (is (= #:block{:uid "c" :string "I agree" :page {:block/uid "p" :node/title "Plan"} :open "a"}
                                  (dissoc (first @found) :block/path)))
                           (is (= ["a" "t" "u"] (map :block/uid (:block/path (first @found)))))
                           (is (= "b" (:block/open (second @found))))
                           (done))))))))


(deftest answers-only-the-newest-question
  (async done
         (let [found (atom [])
               ask!  (fn [text] (find/blocks! ::me {:text text} {:limit 5 :on-found #(swap! found conj text)}))]
           (ask! "d")
           (ask! "dr")
           (soon (fn []
                   (is (= ["dr"] (map (comp :text :query) @asked)))
                   (ask! "dra")
                   (answer! (first @asked) {:data []})
                   (soon (fn []
                           (answer! (second @asked) {:data []})
                           (find/forget! ::me)
                           (soon (fn []
                                   (is (= [] @found))
                                   (done))))))))))


(defn- with-search-by-meaning!
  [enabled?]
  (reset! rf-db/app-db (session/signed-in {} {:search-by-meaning-enabled enabled?})))


(deftest finds-blocks-by-what-they-mean
  (async done
         (let [found (atom nil)]
           (with-search-by-meaning! true)
           (find/blocks-like! ::me "heat" {:limit 5 :on-found (fn [_] (reset! found :too-early))})
           (find/blocks-like! ::me "heating" {:limit 5 :on-found #(reset! found %)})
           (is (= [] @asked) "Not while someone types.")
           (soon (fn []
                   (is (= [["/blocks" {:like "heating" :limit 5}]] (map (juxt :path :query) @asked)))
                   (answer! (first @asked) {:data [json {:uid "b" :string "The boiler" :page {:uid "h" :title "House"} :path []}]})
                   (soon (fn []
                           (is (= [["c" "I agree" "a"] ["b" "The boiler" "b"]]
                                  (map (juxt :block/uid :block/string :block/open) @found)))
                           (done))))))))


(deftest asks-nothing-of-a-server-that-cannot-search-by-meaning
  (async done
         (with-search-by-meaning! false)
         (find/blocks-like! ::me "heating" {:limit 5 :on-found #(is false "It found something.")})
         (soon (fn []
                 (is (= [] @asked))
                 (done)))))


(deftest only-a-search-for-words-says-that-it-failed
  (async done
         (let [told (atom [])
               fail #(rf/dispatch (conj (:on-failure %) {:status 503}))]
           (rf/reg-fx :toast #(swap! told conj %))
           (with-search-by-meaning! true)
           (find/blocks-like! ::meaning "heating" {:limit 5 :on-found #(is false "It found something.")})
           (soon (fn []
                   (fail (last @asked))
                   (soon (fn []
                           (is (= [] @told))
                           (find/blocks! ::words {:text "heating"} {:limit 5 :on-found #(is false "It found something.")})
                           (soon (fn []
                                   (fail (last @asked))
                                   (soon (fn []
                                           (is (= 1 (count @told)))
                                           (done))))))))))))
