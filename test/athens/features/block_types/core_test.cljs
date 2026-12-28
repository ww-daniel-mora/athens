(ns athens.features.block-types.core-test
  (:require
    [athens.features.block-types.core :as block-types]
    [cljs.test :refer-macros [deftest is testing use-fixtures]]
    [re-frame.core :as rf]
    [reagent.core :as r]
    [reagent.ratom :as ratom]))


(def ^:private flags (r/atom {}))


;; The plain block of the app, when another test loaded it.
;; The brick has no way to take a way back.
(def ^:private ways @#'block-types/ways)


(def ^:private app-ways (atom nil))
(def ^:private restore (atom nil))


(def ^:private stock "[[test/stock]]")
(def ^:private family :test/family)


(defn- drawn-by
  "A renderer that says who it is and what it was given, in every part of the protocol."
  [who context]
  (reify block-types/BlockTypeProtocol
    (text-view [_ data attr] [who :text data attr context])

    (inline-ref-view [_ data attr ref-uid uid callbacks crumbs?] [who :inline data attr ref-uid uid callbacks crumbs?])

    (outline-view [_ data callbacks] [who :outline data callbacks])

    (supported-transclusion-scopes [_] #{who})

    (transclusion-view [_ block-el block-uid callback scope] [who :embed block-el block-uid callback scope])

    (zoomed-in-view [_ data callbacks] [who :zoomed data callbacks])

    (supported-breadcrumb-styles [_] #{who :string})

    (breadcrumbs-view [_ data callbacks style] [who :crumbs data callbacks style])

    (card-view [_ uid context] [who :card uid context])))


(defn- way
  [who & {:as more}]
  (merge {:renderer #(drawn-by who %)} more))


(use-fixtures :each
  {:before (fn []
             (reset! flags {:stock true})
             (reset! restore (rf/make-restore-fn))
             (rf/reg-sub-raw :feature-flags (fn [_ _] (ratom/make-reaction (fn [] @flags))))
             (rf/clear-subscription-cache!)
             (reset! app-ways @ways)
             (block-types/register! :default (way :plain)))
   :after  (fn []
             (reset! ways @app-ways)
             (@restore)
             (rf/clear-subscription-cache!))})


(defn- who
  [entity-type]
  (first (block-types/outline-view (:renderer (block-types/renderer-for entity-type)) {} {})))


(deftest adding-a-way-to-draw-a-type
  (testing "draws the type that it names, and no other"
    (block-types/register! stock (way :stock))
    (is (= :stock (who stock)))
    (is (= :plain (who "[[test/stoc]]")))
    (is (= :plain (who "[[TEST/STOCK]]"))))
  (testing "replaces the way that had the name"
    (is (nil? (block-types/register! stock (way :second))))
    (is (= :second (who stock))))
  (testing "draws every type that it matches, before the names"
    (block-types/register! stock (way :stock))
    (block-types/register! family (way :family :matches? #(re-find #"^\[\[test/" %)))
    (is (= :family (who "[[test/member1]]")))
    (is (= :family (who stock)))
    (is (= :plain (who "[[other]]"))))
  (testing "never asks a way whether it draws a block without a type"
    (block-types/register! family (way :family :matches? (fn [_] true)))
    (is (= :plain (who nil))))
  (testing "gives the renderer the context"
    (swap! ways dissoc family)
    (block-types/register! stock (way :stock))
    (is (= [:stock :text "data" "attr" {:linked-ref-data 1}]
           (block-types/text-view (:renderer (block-types/renderer-for stock {:linked-ref-data 1})) "data" "attr")))
    (is (= {} (last (block-types/text-view (:renderer (block-types/renderer-for stock)) "data" "attr"))))))


(deftest how-to-draw-a-block
  (block-types/register! stock (way :stock :switch :stock))
  (block-types/register! family (way :family :matches? #{"[[member]]"}))
  (testing "is the plain block for a type that nothing draws"
    (is (= :plain (who "[[unknown]]")))
    (is (= :plain (who nil))))
  (testing "is the plain block for a type that is turned off"
    (is (= :stock (who stock)))
    (reset! flags {:stock false})
    (r/flush)
    (is (= :plain (who stock)))
    (reset! flags {})
    (r/flush)
    (is (= :plain (who stock)) "a switch that nobody set is off"))
  (testing "has a key that changes when another way draws the block"
    (reset! flags {:stock true})
    (r/flush)
    (is (= stock (:key (block-types/renderer-for stock))))
    (is (= family (:key (block-types/renderer-for "[[member]]"))))
    (is (= "[[unknown]]" (:key (block-types/renderer-for "[[unknown]]"))))
    (is (nil? (:key (block-types/renderer-for nil))))
    (reset! flags {:stock false})
    (r/flush)
    (is (nil? (:key (block-types/renderer-for stock)))))
  (testing "is followed by a view"
    (reset! flags {:stock true})
    (r/flush)
    (let [seen (atom [])
          view (r/track! (fn [] (swap! seen conj (who stock))))]
      (reset! flags {:stock false})
      (r/flush)
      (reset! flags {:stock true})
      (r/flush)
      (is (= [:stock :plain :stock] @seen))
      (r/dispose! view))))


(deftest the-properties-that-a-drawn-block-shows-itself
  (block-types/register! family (way :family
                                     :matches? #{"[[member]]" "[[other]]"}
                                     :slots (fn [entity-type] [entity-type "Status"])))
  (testing "are named by the way that draws it, for its type"
    (is (= ["[[member]]" "Status"] (:slots (block-types/renderer-for "[[member]]"))))
    (is (= ["[[other]]" "Status"] (:slots (block-types/renderer-for "[[other]]")))))
  (testing "are nil when the way names none"
    (is (nil? (:slots (block-types/renderer-for "[[unknown]]"))))
    (is (nil? (:slots (block-types/renderer-for nil))))))


(deftest what-a-renderer-draws
  (let [renderer (:renderer (block-types/renderer-for nil))]
    (testing "gets what the caller gives, for each part"
      (is (= [:plain :inline 1 2 3 4 5 6] (block-types/inline-ref-view renderer 1 2 3 4 5 6)))
      (is (= [:plain :outline 1 2] (block-types/outline-view renderer 1 2)))
      (is (= #{:plain} (block-types/supported-transclusion-scopes renderer)))
      (is (= [:plain :embed 1 2 3 4] (block-types/transclusion-view renderer 1 2 3 4)))
      (is (= [:plain :zoomed 1 2] (block-types/zoomed-in-view renderer 1 2)))
      (is (= #{:plain :string} (block-types/supported-breadcrumb-styles renderer)))
      (is (= [:plain :crumbs 1 2 3] (block-types/breadcrumbs-view renderer 1 2 3)))
      (is (= [:plain :card 1 2] (block-types/card-view renderer 1 2))))))
