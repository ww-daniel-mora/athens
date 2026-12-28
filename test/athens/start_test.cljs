(ns ^:dev/always athens.start-test
  "What registers itself, an entry of the \"/\" menu or a way to draw blocks, is there
  only when the app loads the namespace that does."
  (:require
    [cljs.test :refer-macros [deftest is]])
  (:require-macros
    [athens.start.reach :refer [unreached]]))


(deftest the-app-loads-everything-that-registers-itself
  (let [{:keys [adding unreached]} (unreached 'athens.core)]
    (is (= ["athens.features.outline.impl.plain"
            "athens.features.queries.core"
            "athens.features.rewriting.core"
            "athens.features.types.core"
            "athens.features.types.impl.typed-block"]
           adding)
        "a new one is added here")
    (is (= [] unreached) "nothing that the app loads requires these, so what they add is gone")))
