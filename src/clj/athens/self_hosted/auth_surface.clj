(ns athens.self-hosted.auth-surface
  "Scans every mounted API entry point (REST routes + the WS protocol) and
  cross-checks it against the checked-in, human-signed-off registry at
  AUTH_SURFACE.edn (project root). Two independent failure modes, both
  hard errors - see test/athens/self_hosted/web/auth_surface_test.clj,
  which wires both into the normal JVM test suite:

  1. DRIFT: a route exists in source but not in the registry (someone
     added an endpoint without classifying it), or vice versa (the
     registry is stale). Route discovery is two-pronged: a static regex
     scan of src/clj/athens/self_hosted/web, src/clj/athens/features and components/web.clj
     for compojure macros (simple on purpose, this is a DSL not general
     Clojure, so a full analyzer is unwarranted for six small route
     files) PLUS a structural walk of web.api-v1's compiled reitit
     router (reitit.core/routes) - regex can't see reitit's route data,
     it isn't macro-shaped, so it needs its own real discovery path
     rather than being silently invisible to this scanner.
  2. UNSIGNED: a registry entry has :auth :none but :signed-off? is not
     literally true. Every unauthenticated endpoint must be an explicit,
     reviewed decision - see the project instruction this namespace
     exists to satisfy: 'get sign off from me on every unauthenticated
     route.'

  Run standalone: clojure -M -e \"(require 'athens.self-hosted.auth-surface) (athens.self-hosted.auth-surface/-main)\"
  from the repo root (paths below are repo-root-relative, matching how
  both the test suite and this one-liner are actually invoked)."
  (:require
    [athens.self-hosted.web.api-v1 :as api-v1]
    [clojure.edn                   :as edn]
    [clojure.java.io               :as io]
    [clojure.pprint                :as pprint]
    [clojure.string                :as str]
    [reitit.core                   :as r]))


(def web-src-dir "src/clj/athens/self_hosted/web")


;; A feature can have routes of its own.
(def features-src-dir "src/clj/athens/features")
(def components-web-file "src/clj/athens/self_hosted/components/web.clj")
(def allowlist-file "AUTH_SURFACE.edn")


(defn- context-prefix
  "The single c/context path prefix a route file's handlers are mounted
  under, if any - each of the current web/*.clj files has at most one."
  [content]
  (some->> (re-find #"c/context\s+\"([^\"]+)\"" content)
           second))


(defn- routes-in
  [file]
  (let [content (slurp file)
        prefix  (or (context-prefix content) "")]
    (for [[_ method path] (re-seq #"\((?:c|compojure)/(GET|POST)\s+\"([^\"]*)\"" content)]
      {:method (keyword (str/lower-case method))
       :path   (let [full (str prefix path)]
                 (if (and (> (count full) 1) (str/ends-with? full "/"))
                   (subs full 0 (dec (count full)))
                   full))
       :file   (str file)})))


(defn- scan-rest-routes
  []
  (->> (concat (mapcat routes-in
                       (->> (mapcat (comp file-seq io/file) [web-src-dir features-src-dir])
                            (filter #(str/ends-with? (.getName %) ".clj"))
                            (map str)))
               (routes-in components-web-file))
       (sort-by (juxt :path :method))
       vec))


(def ^:private reitit-http-methods
  [:get :post :put :delete :patch])


(defn- scan-reitit-routes
  "web.api-v1's router isn't compojure-macro-shaped, so the regex scan
  above can't see it at all - this walks the compiled router's own route
  data (reitit.core/routes) instead, the structural equivalent of
  scan-rest-routes for this one reitit surface. Building the router here
  costs no I/O (see api-v1/make-router's own docstring: route data is
  static, nothing touches the db until a handler actually runs), so a
  nil :conn is a safe throwaway argument purely for enumeration."
  []
  (let [router (api-v1/make-router {:conn nil} nil {:config {:in-memory? true}} nil nil nil nil)]
    (vec
      (for [[path route-data] (r/routes router)
            method             reitit-http-methods
            :when              (contains? route-data method)]
        {:method method :path path :file "web/api_v1.clj (reitit)"}))))


;; Non-compojure entry points this codebase's source doesn't declare as an
;; explicit route (mounted by a middleware/library instead), plus the WS
;; protocol's two event types - both need to be in the registry too, just
;; not discoverable by regex-scanning route macros.
(def known-non-route-entries
  [{:method :get :path "/metrics" :file "make-metrics-handler, on its own listener (components/web.clj)"}
   {:method :get :path "/oidc/login" :file "ring.middleware.oauth2/wrap-oauth2 (athens.features.single-sign-on.core/wrap)"}
   {:method :get :path "/oidc/callback" :file "ring.middleware.oauth2/wrap-oauth2 (athens.features.single-sign-on.core/wrap)"}
   {:method :get :path "/scim/v2" :file "athens.features.provisioning.core/handler, around the routes (components/web.clj)"}
   {:method :ws :path ":presence/hello" :file "web/presence.clj"}
   {:method :ws :path ":op/atomic" :file "web/datascript.clj"}])


(defn scan-all
  []
  (->> (concat (scan-rest-routes) (scan-reitit-routes) known-non-route-entries)
       (sort-by (juxt :path :method))
       vec))


(defn- entry-key
  [e]
  [(:method e) (:path e)])


(defn load-allowlist
  []
  (-> allowlist-file slurp edn/read-string))


(defn diff
  "Returns {:undocumented [...] :stale [...]} - routes found in source with
  no registry entry, and registry entries with no matching route in
  source, respectively. Both are drift and both are errors."
  []
  (let [found     (into #{} (map entry-key) (scan-all))
        allowlist (into #{} (map entry-key) (load-allowlist))]
    {:undocumented (remove #(allowlist (entry-key %)) (scan-all))
     :stale        (remove #(found (entry-key %)) (load-allowlist))}))


(defn unsigned-unauthenticated
  "Registry entries claiming :auth :none without explicit sign-off."
  []
  (->> (load-allowlist)
       (filter #(= :none (:auth %)))
       (remove :signed-off?)))


(defn -main
  [& _]
  (println "=== Auth surface: every mounted API entry point ===\n")
  (doseq [{:keys [method path file]} (scan-all)]
    (let [entry (first (filter #(= (entry-key %) [method path]) (load-allowlist)))]
      (printf "%-5s %-28s auth=%-14s signed-off=%-5s  (%s)%n"
              (str/upper-case (name method))
              path
              (if entry (name (:auth entry)) "???UNDOCUMENTED???")
              (if entry (boolean (:signed-off? entry)) "-")
              file)))
  (let [{:keys [undocumented stale]} (diff)
        unsigned                    (unsigned-unauthenticated)
        problems?                   (or (seq undocumented) (seq stale) (seq unsigned))]
    (when (seq undocumented)
      (println "\nERROR - routes in source with no AUTH_SURFACE.edn entry:")
      (pprint/pprint undocumented))
    (when (seq stale)
      (println "\nERROR - AUTH_SURFACE.edn entries with no matching route in source (stale, remove them):")
      (pprint/pprint stale))
    (when (seq unsigned)
      (println "\nERROR - unauthenticated routes without explicit sign-off (:signed-off? true):")
      (pprint/pprint unsigned))
    (if problems?
      (do (println "\nFAIL") (System/exit 1))
      (println "\nPASS - every route is documented, and every unauthenticated route is signed off."))))
