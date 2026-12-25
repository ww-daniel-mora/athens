(ns athens.common.telemetry-limits
  "How large a client's error report may be. The server refuses a larger one, so
  the client shortens to the same numbers. See docs/adr/0006.")


(def max-chars
  {:message     2000
   :stack       8000
   :route       200
   :app-version 100
   :client-time 64
   :user-agent  300
   :event-id    100
   :breadcrumb  300})


(def max-breadcrumbs 30)


(def max-entries 20)


(defn- shorten
  [s limit]
  (cond-> s
    (and (string? s) (> (count s) limit)) (subs 0 limit)))


(defn fit
  "entry with everything too long cut to its limit."
  [entry]
  (-> (into {}
            (map (fn [[k v]] [k (if-let [limit (max-chars k)] (shorten v limit) v)]))
            entry)
      (update :breadcrumbs #(mapv (fn [line] (shorten line (:breadcrumb max-chars)))
                                  (take-last max-breadcrumbs %)))))
