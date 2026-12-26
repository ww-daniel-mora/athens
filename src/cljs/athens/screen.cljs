(ns athens.screen
  "What the app knows about the device it is on: whether the pointer is a finger,
  whether the screen is narrow, and how to stay clear of the screen's edges.

  The pointer decides how something is operated, and the width how it is laid
  out: a tablet is wide and has no mouse. See doc/adr/0028-mobile-responsive-web.md."
  (:require
    [reagent.core :as r]))


(def ^:private matching
  "Whether the screen matches a media query: a ratom for each query, kept up to
  date for as long as the app runs."
  (memoize
    (fn [query]
      (let [media (.matchMedia js/window query)
            now   (r/atom (.-matches media))]
        (.addEventListener media "change" #(reset! now (.-matches %)))
        now))))


(defn matches?
  "Does the screen match this media query? A view that asks follows the answer."
  [query]
  @(matching query))


(defn coarse-pointer?
  "Is the pointer a finger? A view that asks follows the answer."
  []
  (matches? "(pointer: coarse)"))


(defn narrow?
  "Is the screen narrower than Chakra's `md`? A view that asks follows the
  answer. The query is Chakra's own for `mdDown`: components ask Chakra, and both
  have to change sides at the same width."
  []
  (matches? "(max-width: 47.9975rem)"))


(def edge-padding
  "The padding that keeps the content of a full screen dialog clear of cutouts
  and the gesture bar. Such a dialog takes its height from `--screen-height`, which
  ends at the on-screen keyboard, and has no margin."
  {:pt "var(--safe-area-inset-top)"
   :pr "var(--safe-area-inset-right)"
   :pb "var(--safe-area-inset-bottom)"
   :pl "var(--safe-area-inset-left)"})


(def edge-padding-below-md
  "`edge-padding` for a dialog that fills the screen only below `md`."
  (update-vals edge-padding (fn [inset] {:base inset :md 0})))
