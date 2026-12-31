(ns athens.features.connected-agents.core
  "The AI agents that the single sign-on provider let in for an account, and when each last
  used Athens. Athens learns of an agent when it sends a request. It does not learn that
  someone disconnected it, so an agent that stays away leaves the list after 30 days.

  A function takes the store first."
  (:require
    [athens.features.connected-agents.impl.queries :as queries]
    [athens.lib.sqlite.core                        :as sqlite]
    [clojure.string                                :as str])
  (:import
    (java.time
      Duration
      Instant)))


(defn- now
  ^Instant []
  (Instant/now))


(defn- readable
  "A name as an agent gave it, on one line and not too long. Nil for a blank one."
  [agent-name]
  (when-some [line (some-> agent-name (str/replace #"[\p{Cntrl}\s]+" " ") str/trim not-empty)]
    (subs line 0 (min 100 (count line)))))


(defn saw!
  "Notes that an agent just used Athens for this account, and returns nil. `:client` is the
  id that the provider has for the agent, and `:access` is `:read` or `:write`. `:name` is
  what the agent calls itself. Nil or a blank text keeps the name from before. A longer one
  is cut after 100 characters.

  Saves the time once a minute at most, and a new name or access at once."
  [store user-uid {:keys [client access] agent-name :name}]
  (let [db     (sqlite/connectable store)
        before (queries/connected-agent db {:user_uid user-uid :client client})
        after  {:name (or (readable agent-name) (:name before)) :access (name access)}
        time   (now)]
    (when (or (not= after (select-keys before [:name :access]))
              (.isAfter time (.plusSeconds (Instant/parse (:last-used-at before)) 60)))
      (queries/save-connected-agent! db (assoc after :user_uid user-uid :client client :now (str time))))
    nil))


(defn mine
  "Returns the agents that used Athens for this account in the last 30 days, the latest
  first, each with these keys:

  - `:agent/client`
  - `:agent/name`, or nil while the agent has not said it
  - `:agent/access`, `:read` or `:write`
  - `:agent/last-used-at`, an instant in UTC as ISO 8601 text

  Returns an empty vector when there are none."
  [store user-uid]
  (mapv (fn [{:keys [client access last-used-at] agent-name :name}]
          {:agent/client       client
           :agent/name         agent-name
           :agent/access       (keyword access)
           :agent/last-used-at last-used-at})
        (queries/connected-agents-since (sqlite/connectable store)
                                        {:user_uid user-uid :since (str (.minus (now) (Duration/ofDays 30)))})))
