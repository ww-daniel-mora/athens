(ns athens.effects
  (:require
    [athens.api]
    [athens.lib.logging.core     :as log]
    [athens.util                 :as util]
    [day8.re-frame.async-flow-fx]
    [re-frame.core               :as rf]))


;; Effects

(rf/reg-fx
  :alert/js!
  (fn [message]
    (js/alert message)))


;; `opts` as for `athens.util/toast`.
(rf/reg-fx
  :toast
  (fn [opts]
    (util/toast opts)))


(rf/reg-fx
  :confirm/js!
  (fn [[message true-cb false-cb]]
    (if (js/window.confirm message)
      (true-cb)
      (false-cb))))


(rf/reg-fx
  :invoke-callback
  (fn [callback]
    (log/debug "Invoking callback")
    (callback)))
