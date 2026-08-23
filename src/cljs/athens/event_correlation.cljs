(ns athens.event-correlation
  "Tracks which :op/atomic :event/id's are currently in flight (dispatched
  to the backend, not yet resolved/rejected) - the direct, smaller-scoped
  successor to athens.utils.sentry's tx-active/span-stack pattern, minus the
  SDK. Lives in its own leaf namespace, not inside athens.events or
  athens.telemetry, specifically to avoid a require cycle: events.cljs needs
  to call into it, and telemetry.cljs needs to read from it, so neither can
  own it.

  Ordered vector, not a single atom/set - multiple :op/atomic events
  genuinely can be in flight concurrently (that's the documented reason
  athens.events/wait-for-rft keys state by :event/id rather than event
  name), so a single-slot atom would silently attribute a warn/error to the
  wrong event when more than one is in flight. `current` returns the
  most-recently-started still-in-flight id as a best-effort guess - correct
  for the common 0-1 case, degrades gracefully otherwise.")


(defonce in-flight (atom []))


(defn track!
  [event-id]
  (swap! in-flight conj event-id))


(defn untrack!
  [event-id]
  (swap! in-flight (fn [ids] (vec (remove #{event-id} ids)))))


(defn current
  []
  (peek @in-flight))
