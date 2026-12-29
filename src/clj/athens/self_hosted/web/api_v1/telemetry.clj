(ns athens.self-hosted.web.api-v1.telemetry
  "Client-originated warn/error signals, forwarded through
  clojure.tools.logging under a distinct \"athens.client\" logger name so
  they land in the exact same stdout/docker-logs stream every other
  server log line already goes to (src/clj/logback.xml's single
  ConsoleAppender) - never a third-party sink of any kind, see
  docs/adr/0006. It takes a session: a token is for the graph
  (docs/adr/0017). Deliberately not :none
  despite errors sometimes happening around auth boundaries: this
  codebase has no rate-limiting or request-body-size middleware
  anywhere, so an unauthenticated sink would be a new, unbounded,
  attacker-reachable free-text write surface with nothing to fall back
  on. Accepted cost: telemetry for pre-login/session-just-expired
  errors is dropped client-side, by design."
  (:require
    [athens.self-hosted.web.api-v1.schema :as v1-schema]
    [clojure.string                       :as str]
    [clojure.tools.logging                :as log]))


(def ^:private logger-name "athens.client")


(defn- format-entry
  "event-id comes first - it's the token both this line and the backend's
  own MDC-tagged log lines for the same op (see components/web.clj's
  receive-handler) share, so a single `grep event-id=<id>` across the log
  stream surfaces both sides of one operation."
  [actor {:keys [message route app-version client-time user-agent stack breadcrumbs event-id]}]
  (str "event-id=" event-id
       " actor=" (:user/uid actor)
       " route=" route
       " app-version=" app-version
       " client-time=" client-time
       " user-agent=" user-agent
       " message=" message
       (when (seq breadcrumbs)
         (str "\nbreadcrumbs:\n" (str/join "\n" breadcrumbs)))
       (when stack
         (str "\nstack:\n" stack))))


(defn- telemetry-handler
  [{:keys [actor parameters]}]
  (let [entries (get-in parameters [:body :entries])]
    (doseq [{:keys [level] :as entry} entries]
      (log/log logger-name (keyword level) nil (format-entry actor entry)))
    {:status 204}))


(defn routes
  []
  ["/telemetry"
   {:of-account true
    :post {:access      :session
           :openapi     {:operationId "sendLog" :security [{:session []}]}
           :tags        ["Server"]
           :summary     "Put errors of a client in the log of the server"
           :description "They go nowhere else."
           :parameters  {:body v1-schema/telemetry-body}
           :responses   (merge {204 {}} (v1-schema/problems 403))
           :handler     telemetry-handler}}])
