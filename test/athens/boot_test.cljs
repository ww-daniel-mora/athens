(ns athens.boot-test
  (:require
    [athens.boot                :as boot]
    [athens.features.types.core :as types]
    [cljs.test                  :refer-macros [deftest is]]
    [re-frame.core              :as rf]))


(deftest a-new-connection-asks-for-the-types
  (let [asked (atom [])]
    (is (some #{[::boot/load-types]} (boot/on-connected nil))
        "so that the menu for / shows them at the first key")
    (with-redefs [types/all (fn
                              ([] nil)
                              ([f] (swap! asked conj f)))]
      (rf/dispatch-sync [::boot/load-types]))
    (is (= 1 (count @asked)))))
