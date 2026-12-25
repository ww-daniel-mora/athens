(ns athens.views.visual-viewport-test
  "useVisualViewport against a stand-in for window.visualViewport: no test
  browser has an on-screen keyboard. The layout viewport is the test window's
  own."
  (:require
    ["/components/hooks/useVisualViewport" :refer [useVisualViewport]]
    ["react" :as react]
    ["react-dom/client" :as react-dom-client]
    [cljs.test :refer-macros [deftest is testing]]))


(defn- harness
  []
  (useVisualViewport)
  nil)


(defn- layout-height
  []
  (.. js/document -documentElement -clientHeight))


(defn- layout-width
  []
  (.. js/document -documentElement -clientWidth))


(defn- inset
  []
  (.. js/document -documentElement -style (getPropertyValue "--keyboard-inset")))


(defn- with-hook
  "Mounts the hook over a fake visual viewport and calls `f` with a function
  that changes the viewport and fires one of its events."
  [f]
  (let [viewport  (js/EventTarget.)
        original  (js/Object.getOwnPropertyDescriptor js/window "visualViewport")
        container (.createElement js/document "div")
        act-env   (.-IS_REACT_ACT_ENVIRONMENT js/globalThis)
        change!   (fn [event values]
                    (js/Object.assign viewport (clj->js values))
                    (.dispatchEvent viewport (js/Event. event)))]
    (js/Object.assign viewport #js {:width     (layout-width)
                                    :height    (layout-height)
                                    :offsetTop 0
                                    :scale     1})
    (js/Object.defineProperty js/window "visualViewport" #js {:configurable true
                                                              :get          (fn [] viewport)})
    (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) true)
    (let [root (react-dom-client/createRoot container)]
      (try
        (react/act #(.render root (react/createElement harness)))
        (f change!)
        (finally
          (react/act #(.unmount root))
          (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) act-env)
          (js/Object.defineProperty js/window "visualViewport" original))))))


(deftest keyboard-inset
  (let [height   (layout-height)
        width    (layout-width)
        keyboard (js/Math.round (/ height 2))]
    (is (< 200 height) "the test window is tall enough for a keyboard")
    (with-hook
      (fn [change!]
        (testing "no keyboard"
          (is (= "0px" (inset))))

        (testing "keyboard up"
          (change! "resize" {:height (- height keyboard)})
          (is (= (str keyboard "px") (inset))))

        (testing "the browser pans towards the focused field, covering less"
          (change! "scroll" {:offsetTop 40})
          (is (= (str (- keyboard 40) "px") (inset)))
          (change! "scroll" {:offsetTop 0}))

        (testing "keyboard down again"
          (change! "resize" {:height height})
          (is (= "0px" (inset))))

        (testing "pinch zoom is not a keyboard"
          (change! "resize" {:height (/ height 2) :width (/ width 2) :scale 2 :offsetTop (/ height 4)})
          (is (= "0px" (inset)))
          (change! "resize" {:height height :width width :scale 1 :offsetTop 0}))

        (testing "an address bar sliding in is not a keyboard"
          (change! "resize" {:height (- height 56)})
          (is (= "0px" (inset))))

        (testing "a keyboard while zoomed is still a keyboard"
          (change! "resize" {:height (/ (- height keyboard) 2) :width (/ width 2) :scale 2
                             :offsetTop (/ (+ height keyboard) 2)})
          (is (= "0px" (inset)) "panned to the bottom: nothing below the visible part")
          (change! "scroll" {:offsetTop 0})
          (is (= (str keyboard "px") (inset)) "never more than the keyboard's height"))))
    (is (= "" (inset)) "removed on unmount")))


(deftest focused-field-is-scrolled-into-view
  (let [height (layout-height)
        field  (.createElement js/document "textarea")
        calls  (atom 0)]
    (set! (.-scrollIntoView field) (fn [_] (swap! calls inc)))
    (.appendChild (.-body js/document) field)
    (try
      (.focus field)
      (with-hook
        (fn [change!]
          (change! "resize" {:height (- height 56)})
          (is (zero? @calls) "not for an address bar")
          (change! "resize" {:height (/ height 2)})
          (is (= 1 @calls) "once the keyboard is up")
          (change! "scroll" {:offsetTop 10})
          (change! "resize" {:height (/ height 2)})
          (is (= 1 @calls) "not while only panning")
          (change! "resize" {:height (- (/ height 2) 40)})
          (is (= 2 @calls) "again when the keyboard grows")
          (change! "resize" {:height height :offsetTop 0})
          (is (= 2 @calls) "not when it goes away")))
      (finally
        (.remove field)))))
