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


;; Loads another address of this server. With `:replace?` the way back in the browser does
;; not lead here again.
(rf/reg-fx
  :leave-for!
  (fn [{:keys [address replace?]}]
    (let [url        (js/URL. address (.-href js/location))
          page       #(str (.-origin %) (.-pathname %) (.-search %))
          same-page? (= (page url) (page js/location))]
      ;; In a task of its own. What listens to the end of the page dispatches, which an
      ;; event cannot do.
      (js/setTimeout
        (fn []
          (if replace?
            (.replace js/location (.-href url))
            (.assign js/location (.-href url)))
          ;; The browser stays on the page when only the part after the # is another.
          (when same-page?
            (.reload js/location)))))))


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
