(ns athens.self-hosted.web.api-v1.telemetry
  "Client-originated warn/error signals, forwarded through
  clojure.tools.logging under a distinct \"athens.client\" logger name so
  they land in the exact same stdout/docker-logs stream every other
  server log line already goes to (src/clj/logback.xml's single
  ConsoleAppender) - never a third-party sink of any kind, see
  docs/adr/0006. :dual-auth, matching every other real /api/v1 data
  route (see api_v1.clj's namespace docstring) - deliberately not :none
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
  [actor {:keys [message route app-version client-time user-agent stack breadcrumbs]}]
  (str "actor=" (:user/uid actor)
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
    {:status 200 :body {:ok true :accepted (count entries)}}))


(defn routes
  []
  ["/telemetry"
   {:post {:summary    "Ingest a small batch of client-side warn/error log entries, forwarded to the server's own log stream. No third-party service involved - see docs/adr/0006."
           :parameters {:body v1-schema/telemetry-body}
           :responses  {200 {:body v1-schema/telemetry-accepted}}
           :handler    telemetry-handler}}])
