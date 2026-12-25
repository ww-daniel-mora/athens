(ns athens.screen
  "What the app knows about the device it is on: whether the pointer is a finger,
  whether the screen is narrow, and how to stay clear of the screen's edges.

  The pointer decides how something is operated, and the width how it is laid
  out: a tablet is wide and has no mouse. See doc/adr/0028-mobile-responsive-web.md."
  (:require
    [re-frame.core :as rf]))


(defn- media-query
  [query]
  (when (exists? js/window)
    (.matchMedia js/window query)))


(defonce ^:private coarse-pointer
  (media-query "(pointer: coarse)"))


;; Below Chakra's `md`.
(defonce ^:private narrow-viewport
  (media-query "(max-width: 47.9375em)"))


(rf/reg-event-db
  ::set
  (fn [db [_ k matches?]]
    (assoc db k matches?)))


(defn- value
  [db k query]
  (if (contains? db k)
    (get db k)
    (boolean (some-> query .-matches))))


(defn coarse-pointer?
  "Is the pointer a finger? For event handlers; a view subscribes to
  `:pointer/coarse?`."
  [db]
  (value db ::coarse? coarse-pointer))


(rf/reg-sub
  :pointer/coarse?
  (fn [db _]
    (coarse-pointer? db)))


(rf/reg-sub
  :viewport/narrow?
  (fn [db _]
    (value db ::narrow? narrow-viewport)))


(defonce listeners
  (doseq [[k query] {::coarse? coarse-pointer
                     ::narrow? narrow-viewport}
          :when     query]
    (.addEventListener query "change" #(rf/dispatch [::set k (.-matches %)]))))


(def edge-padding
  "The padding that keeps the content of a full screen dialog clear of cutouts
  and the gesture bar."
  {:pt "var(--safe-area-inset-top)"
   :pr "var(--safe-area-inset-right)"
   :pb "var(--safe-area-inset-bottom)"
   :pl "var(--safe-area-inset-left)"})


(def edge-padding-below-md
  "`edge-padding` for a dialog that fills the screen only below `md`."
  (update-vals edge-padding (fn [inset] {:base inset :md 0})))
