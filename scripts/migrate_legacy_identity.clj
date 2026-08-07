;; One-time transform for the mandatory-identity migration (see
;; docs/AUTH_DESIGN.md's update note and the identity-architecture plan it
;; links). Historical events, written before accounts existed or before the
;; write path stamped :event/user-uid, carry no real account attribution -
;; Fluree's event log is immutable, so this can't be fixed in place. Instead:
;; export the ordered event stream (`athens-cli save`), run every event
;; through this transform, then replay the result into a fresh ledger
;; (`athens-cli load`), exactly the same export -> transform -> replay
;; pattern already proven for the Fluree 1.x->2.0.3 cutover
;; (FLUREE_UPGRADE_PLAN.md).
;;
;; Per an explicit product decision (not a fuzzy per-user reconciliation,
;; and not attempted here): every event is attributed to a single given
;; admin account. There is no reliable, durable identifier anywhere in
;; historical data that could tie a self-reported presence username to one
;; specific real account, so this is the only honest, non-speculative
;; choice - see the identity-architecture plan for the full reasoning.
;;
;; The admin account's own :user/invite + :user/complete-invite events are
;; moved to the front of the replay order, ahead of everything else. A
;; first attempt at this migration instead left pre-account events
;; unstamped and discovered why during replay: a :event/user lookup-ref
;; must resolve to an account that already exists in the db at the point
;; its event is transacted (each event is its own transact! call, replayed
;; in order), so stamping an account's uid onto an event that predates its
;; own creation produces an unresolvable forward reference. Reordering
;; instead of skipping means every event ends up attributed, none left
;; nobody's - the account's *creation* is moved earlier in replay order,
;; not fabricated; :event/create-time on every event (including the moved
;; pair) is left untouched, so displayed history stays factually accurate
;; even though ledger replay order changed. The invite/complete-invite
;; events themselves are not stamped with :event/user-uid, matching how
;; the real write path never stamps them either (admin.clj's invite-handler
;; and auth.clj's bootstrap-handler call process-event! directly over HTTP,
;; not through atomic-op-handler's WS/REST identity-stamping path).
;;
;; Usage:
;;   clojure -M scripts/migrate-legacy-identity.clj <in.edn> <out.edn> <admin-user-uid>
(ns migrate-legacy-identity
  (:require
    [clojure.edn :as edn]))


(defn- op-type
  [data]
  (get-in data [:event/op :op/type]))


(defn- find-admin-account-events
  "Returns [invite-event complete-invite-event other-events], where the
  first two are admin-uid's own :user/invite and its matching
  :user/complete-invite (joined on invite-token), pulled out of events in
  their original relative order, and other-events is everything else, also
  in original relative order."
  [events admin-uid]
  (let [invite       (some (fn [[_ data :as e]]
                            (when (and (= :user/invite (op-type data))
                                       (= admin-uid (str (get-in data [:event/op :op/args :user/uid]))))
                              e))
                           events)
        invite-token (get-in invite [1 :event/op :op/args :user/invite-token])
        complete     (some (fn [[_ data :as e]]
                            (when (and (= :user/complete-invite (op-type data))
                                       (= invite-token (get-in data [:event/op :op/args :user/invite-token])))
                              e))
                           events)
        moved        #{invite complete}]
    [invite complete (remove moved events)]))


(defn -main
  [in-path out-path admin-uid]
  (let [events                              (edn/read-string (slurp in-path))
        [invite complete other]            (find-admin-account-events events admin-uid)
        _                                   (when (or (nil? invite) (nil? complete))
                                              (throw (ex-info "Could not find both :user/invite and a matching :user/complete-invite for admin-uid"
                                                              {:admin-uid admin-uid
                                                               :invite-found? (some? invite)
                                                               :complete-found? (some? complete)})))
        backfilled                          (count (remove (fn [[_ data]] (contains? data :event/user-uid)) other))
        stamped-other                       (mapv (fn [[id data]]
                                                    [id (cond-> data
                                                          (not (contains? data :event/user-uid))
                                                          (assoc :event/user-uid admin-uid))])
                                                  other)
        migrated                            (into [invite complete] stamped-other)]
    (spit out-path (pr-str migrated))
    (println "Transformed" (count events) "events - moved :user/invite +"
             ":user/complete-invite to the front, backfilled" backfilled
             "of the remaining" (count other) "events with :event/user-uid" admin-uid)))


(apply -main *command-line-args*)
