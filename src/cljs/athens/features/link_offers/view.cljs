(ns ^:no-doc athens.features.link-offers.view
  "The card on screen. Only the page frame uses this."
  (:require
    ["/components/LinkOffers/LinkOffers" :refer [LinkOffers]]
    [athens.features.link-offers.core :as link-offers]))


(defn card
  []
  (when-let [{:keys [uid offers]} (link-offers/current)]
    [:> LinkOffers {:uid     uid
                    :offers  offers
                    :onPick  link-offers/pick!
                    :onLink  link-offers/link!
                    :onClose link-offers/close!}]))
