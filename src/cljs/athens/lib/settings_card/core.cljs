(ns athens.lib.settings-card.core
  "The shape that every card in a section of Settings has."
  (:require
    ["@chakra-ui/react" :refer [Text Heading Box Flex]]))


(defn card
  "Draws a card of Settings: the heading `:title`, the line `:glance` below it, then
  `children`, then the line `:help`. Leaves out each of the three that is nil: the only
  card of a section needs no `:title`, as the section has one. The last card in its parent
  has no line below it."
  [{:keys [title glance help]} & children]
  (into [:> Flex {:direction "column"
                  :gap "0.9rem"
                  :py 5
                  :minWidth 0
                  :_notLast {:borderBottom "1px solid" :borderColor "separator.divider"}}
         (when (or title glance)
           [:> Box {}
            (when title [:> Heading {:as "h4" :size "sm"} title])
            (when glance [:> Text {:fontSize "sm" :color "foreground.secondary"} glance])])]
        (concat children
                (when help
                  [[:> Box {:fontSize "sm" :color "foreground.secondary"} help]]))))
