(ns athens.self-hosted.version
  "Reads the version baked into the jar at build time by
  scripts/generate-version-resource.mjs (server:uberjar's first step) -
  the deployed jar has no access to package.json at runtime
  (athens.dockerfile only copies the built jar and run script)."
  (:require
    [clojure.java.io :as io]
    [clojure.string  :as str]))


(defn current
  "\"dev\" when the resource is missing - e.g. running from source via
  server:repl/server:test rather than the built uberjar, which never ran
  the generation step."
  []
  (if-let [resource (io/resource "athens-version.txt")]
    (str/trim (slurp resource))
    "dev"))
