(ns athens.self-hosted.time
  "Times as the API sends them."
  (:import
    (java.time
      Instant)))


(defn text
  "Returns milliseconds since 1970 as text, like `2026-01-31T12:00:00Z`."
  [ms]
  (str (Instant/ofEpochMilli ms)))
