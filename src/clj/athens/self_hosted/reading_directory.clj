(ns athens.self-hosted.reading-directory
  "Reads the LDAP directory again and again, for as long as the server runs."
  (:require
    [athens.lib.ldap.core    :as ldap]
    [athens.lib.logging.core :as log])
  (:import
    (clojure.lang
      ExceptionInfo)
    (java.util.concurrent
      Executors
      ScheduledExecutorService
      TimeUnit)))


(def ^:private minute-ms 60000)


(defn- read-and-follow!
  "Returns what is wrong, as `follow!` does."
  [read-all follow!]
  (let [found (try
                (read-all)
                (catch ExceptionInfo ex
                  {:unread (ex-message ex)}))]
    (if-some [why (:unread found)]
      [{:external-id nil :why why}]
      (follow! found))))


(defn- tell-news!
  "A problem is in the log once, and not again each time that the directory is read."
  [told problems]
  (let [now (set problems)]
    (doseq [{:keys [external-id why]} (remove (or @told #{}) problems)]
      (log/warn "The LDAP directory:" why (cond-> {} external-id (assoc :id external-id))))
    (when (and (empty? now) (not= now @told))
      (log/info "Athens has everyone and every group of the LDAP directory."))
    (reset! told now)))


(defn start!
  "Reads the directory of `settings` now, and then every `:minutes`. `follow!` gets what was
  read, and returns what it refused, as `provisioning/follow!` does. Returns what `stop!`
  takes.

  While the directory cannot be read, everything stays as it was. Throws when the settings
  are wrong, see `athens.lib.ldap.core/reader`."
  [{:keys [minutes] :as settings} follow!]
  (when-not (pos-int? minutes)
    (throw (ex-info "The setting :minutes of :ldap has to be a whole number, at least 1." {})))
  (let [read-all (ldap/reader settings)
        told     (atom nil)]
    (doto (Executors/newSingleThreadScheduledExecutor)
      (.scheduleWithFixedDelay (fn []
                                 ;; One that throws would be the last.
                                 (try
                                   (tell-news! told (read-and-follow! read-all follow!))
                                   (catch Exception ex
                                     ;; Not its message, which can hold a name.
                                     (log/warn "Could not follow the LDAP directory." {:error (.getName (class ex))}))))
                               0 (* minutes minute-ms) TimeUnit/MILLISECONDS))))


(defn stop!
  "Ends what `start!` started. Returns nil."
  [^ScheduledExecutorService reading]
  (.shutdownNow reading)
  nil)
