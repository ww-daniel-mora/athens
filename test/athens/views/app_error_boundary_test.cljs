(ns athens.views.app-error-boundary-test
  (:require
    ["/components/App/AppErrorBoundary" :refer [AppErrorBoundary]]
    ["/theme/theme" :refer [theme]]
    ["@chakra-ui/react" :refer [ChakraProvider]]
    ["react" :as react]
    ["react-dom/client" :as react-dom-client]
    [cljs.test :refer-macros [deftest is]]
    [clojure.string :as str]))


(defn- broken
  []
  (throw (js/Error. "broken on purpose")))


(deftest a-component-that-throws-leaves-a-way-back
  (let [container (.createElement js/document "div")
        root      (.createRoot react-dom-client container #js {:onCaughtError (fn [_ _])})
        act-env   (.-IS_REACT_ACT_ENVIRONMENT js/globalThis)]
    (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) true)
    (try
      (react/act #(.render root (react/createElement
                                  ChakraProvider #js {:value theme}
                                  (react/createElement AppErrorBoundary nil
                                                       (react/createElement broken)))))
      (is (some? (.querySelector container "[role=alert]")))
      (is (str/includes? (.-textContent (.querySelector container "button")) "Reload"))
      (finally
        (react/act #(.unmount root))
        (set! (.-IS_REACT_ACT_ENVIRONMENT js/globalThis) act-env)))))
