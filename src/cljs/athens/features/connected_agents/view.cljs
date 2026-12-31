(ns ^:no-doc athens.features.connected-agents.view
  "The card of your connected agents in Settings."
  (:require
    ["/timeAgo.js" :refer [timeAgo]]
    ["@chakra-ui/react" :refer [Box Flex Link Text]]
    [athens.features.connected-agents.impl.events :as events]
    [athens.lib.settings-card.core                :as settings-card]
    [re-frame.core                                :refer [dispatch subscribe]]))


(def ^:private guide "https://github.com/ww-daniel-mora/athens/blob/main/docs/MCP.md#see-and-disconnect-an-agent")


(defn- agent-row
  [{:agent/keys [client last-used-at] agent-name :agent/name}]
  [:> Flex {:as "li" :gap 2 :align "center" :py 1 :wrap "wrap"}
   [:> Text {:flex "1 1 8rem" :minWidth "6rem" :truncate true} (or agent-name (not-empty client) "An agent")]
   [:> Text {:flexShrink 0 :color "foreground.secondary"} (str "Last used: " (timeAgo last-used-at))]])


(defn card
  "Draws the agents that use Athens for you after you signed in for them, and when each last
  did. Draws nothing while there are none."
  []
  (dispatch [::events/fetch])
  (fn []
    (let [agents @(subscribe [::events/agents])
          error  @(subscribe [::events/error])]
      (when (or error (seq agents))
        [settings-card/card {:title "Connected agents"}
         (when error [:> Text {:color "error"} error])
         (into [:> Box {:as "ul" :listStyleType "none"}]
               (map (fn [agent] ^{:key (:agent/client agent)} [agent-row agent]))
               agents)
         (when (seq agents)
           [:> Link {:href guide :target "_blank" :rel "noreferrer" :fontSize "sm" :alignSelf "flex-start" :color "link" :textDecoration "underline"}
            "How to disconnect"])]))))
