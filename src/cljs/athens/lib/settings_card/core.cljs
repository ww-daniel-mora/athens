(ns athens.lib.settings-card.core
  "The shape that every card in Settings has."
  (:require
    ["@chakra-ui/react" :refer [Text Heading Box Flex Grid]]))


(defn card
  "Draws a card of Settings: the heading `:title`, the line `:glance` below it, then
  `children`, then the line `:help`. Leaves out `:glance` or `:help` when it is nil. The
  last card in its parent has no line below it."
  [{:keys [title glance help]} & children]
  [:> Grid {:as "section"
            :py 6
            :gap "0.25rem 1.5rem"
            :gridTemplateColumns {:base "1fr" :md "11rem 1fr"}
            :minWidth 0
            :_notLast {:borderBottom "1px solid" :borderColor "separator.divider"}}
   [:> Box
    [:> Heading {:size "sm" :mb 1} title]
    (when glance [:> Text {:fontSize "sm" :color "foreground.secondary"} glance])]
   (into [:> Flex {:direction "column" :gap "0.9rem" :minWidth 0}]
         (concat children
                 (when help
                   [[:> Box {:fontSize "sm" :color "foreground.secondary"} help]])))])
