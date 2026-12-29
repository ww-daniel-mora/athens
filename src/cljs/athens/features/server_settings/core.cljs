(ns athens.features.server-settings.core
  "What holds for the whole of this Athens: the parts that are on, and its status.

  `athens.features.server-settings.view` draws them in Settings, for an admin.")


(defn storage-text
  "Returns the line that says where this Athens keeps assets and how large an upload may
  be, such as `s3 · 25 MB limit`. `backend` is its name and `limit-bytes` the limit. The
  megabytes are whole ones, rounded down. For nil, the backend is `disk` and the limit
  is 0."
  [backend limit-bytes]
  (str (name (or backend "disk")) " · "
       (quot (or limit-bytes 0) (* 1024 1024)) " MB limit"))
