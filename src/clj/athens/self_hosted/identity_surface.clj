(ns athens.self-hosted.identity-surface
  "Scans every atomic op's :op/args schema (common-events.graph.schema's
  single source of truth for what's valid) for identity-shaped field
  names, and cross-checks them against the checked-in, human-reviewed
  registry at IDENTITY_SURFACE.edn (project root). Mirrors
  self-hosted.auth-surface's own scan+registry+sign-off discipline,
  applied to a different, related failure mode.

  Why this exists: an atomic op's :op/args must not carry a value claiming
  'this uid performed this action'. Authorship comes only from the server-
  stamped scalar :event/user. Account, invitation, and credential operations
  live in SecureStore and cannot appear in this graph vocabulary.

  Every op/args field whose name looks identity-shaped (see
  identity-shaped-field? below) must have a matching IDENTITY_SURFACE.edn
  entry, classified:
    :target - legitimately names a THIRD PARTY as the SUBJECT of the op
      (for example, a content block UID) - the sender's permission to
      perform the op is what makes this safe, not the target matching
      the sender. Requires a :justification.
    :self   - this field must NEVER appear in op/args at all: it claims
      'the sender performed/owns this', which must always come from
      authenticated-sender instead. A field classified :self existing in
      the live scan IS the bug - fix it by removing the field from
      op/args and deriving it from authenticated-sender in the resolver
      (see the two fixed instances above for the exact pattern), don't
      write a :justification for it.

  Run standalone: clojure -M -e \"(require 'athens.self-hosted.identity-surface) (athens.self-hosted.identity-surface/-main)\""
  (:require
    [athens.common-events.graph.schema :as schema]
    [clojure.edn                       :as edn]
    [clojure.pprint                    :as pprint]
    [malli.core                        :as m]))


(def allowlist-file "IDENTITY_SURFACE.edn")


(def identity-shaped-field-pattern
  "Deliberately broad/over-inclusive - a field like :block/uid or
  :asset/hash will match and need a quick :target classification
  ('obviously fine, this names WHAT the op acts on, not WHO performed
  it') the same way many AUTH_SURFACE.edn entries are 'obviously fine,
  still explicitly justified.' Missing a real instance is the expensive
  failure mode here, not a few extra harmless entries to classify."
  #"(?i)uid|user|assign|author|owner|invited|upload|sender|creator")


(defn identity-shaped-field?
  [field-key]
  (boolean (re-find identity-shaped-field-pattern (name field-key))))


(defn- op-args-fields
  "merged-schema is plain data here (see scan-identity-shaped-fields -
  the whole registry is realized via m/form once, up front, so :ref
  resolution has the full registry context available): [:map [:op/type
  ...] [:op/atomic? ...] [:op/args [:map field...]]] for every real op;
  :composite/consequence's is [:ref ...] instead (no :op/args of its own
  to scan - it only wraps other, already-scanned atomic ops)."
  [op-type merged-schema]
  (when-let [op-args (and (sequential? merged-schema)
                          (some #(and (vector? %) (= :op/args (first %)) %) merged-schema))]
    (let [field-entries (rest (second op-args))]
      (for [entry field-entries]
        {:op op-type :field (first entry)}))))


(defn scan-identity-shaped-fields
  "Walks common-events.graph.schema/atomic-op's own multi-schema registry
  directly - the exact, authoritative data POST /api/v1/ops and the WS
  protocol both validate against, not a parallel guess at what the op
  types are (same reasoning auth-surface's scan-reitit-routes gives for
  walking the compiled router instead of re-deriving its shape). m/form
  is called once on the WHOLE compiled schema (with-common's per-op
  malli.util/merge calls return compiled Schema instances, not plain
  data - form-ing each in isolation loses the registry context :ref
  resolution needs, so this forms the top-level schema instead, which
  resolves everything, including the ::composite-op ref, in one pass)."
  []
  (let [whole-form (m/form (m/schema schema/atomic-op))
        registry   (get-in whole-form [1 :registry])
        multi      (->> registry vals (some #(and (vector? %) (= :multi (first %)) %)))
        entries    (drop 2 multi)]
    (->> entries
         (mapcat (fn [[op-type merged-schema]] (op-args-fields op-type merged-schema)))
         (filter (fn [{:keys [field]}] (identity-shaped-field? field)))
         (sort-by (juxt :op :field))
         vec)))


(defn- entry-key
  [e]
  [(:op e) (:field e)])


(defn load-allowlist
  []
  (-> allowlist-file slurp edn/read-string))


(defn diff
  "Returns {:undocumented [...] :stale [...]} - identity-shaped fields
  found in the live schema with no registry entry, and registry entries
  with no matching field in the live schema, respectively. Both are
  drift and both are errors - same two-sided check as auth-surface/diff."
  []
  (let [found     (into #{} (map entry-key) (scan-identity-shaped-fields))
        allowlist (into #{} (map entry-key) (load-allowlist))]
    {:undocumented (remove #(allowlist (entry-key %)) (scan-identity-shaped-fields))
     :stale        (remove #(found (entry-key %)) (load-allowlist))}))


(defn unclassified-or-self
  "Registry entries missing :classification, or explicitly (and
  incorrectly, per the file's own header) marked :self - a :self entry
  in the checked-in registry would mean someone documented a forged-
  attribution field as accepted rather than fixing it."
  []
  (->> (load-allowlist)
       (filter #(not= :target (:classification %)))))


(defn -main
  [& _]
  (println "=== Identity surface: every identity-shaped atomic op/args field ===\n")
  (doseq [{:keys [op field]} (scan-identity-shaped-fields)]
    (let [entry (first (filter #(= (entry-key %) [op field]) (load-allowlist)))]
      (printf "%-24s %-22s classification=%-8s  (%s)%n"
              op
              field
              (if entry (name (:classification entry)) "???UNDOCUMENTED???")
              (if entry (:justification entry) "-"))))
  (let [{:keys [undocumented stale]} (diff)
        bad-entries                 (unclassified-or-self)
        problems?                   (or (seq undocumented) (seq stale) (seq bad-entries))]
    (when (seq undocumented)
      (println "\nERROR - identity-shaped field(s) in source with no IDENTITY_SURFACE.edn entry:")
      (pprint/pprint undocumented))
    (when (seq stale)
      (println "\nERROR - IDENTITY_SURFACE.edn entries with no matching field in source (stale, remove them):")
      (pprint/pprint stale))
    (when (seq bad-entries)
      (println "\nERROR - entries missing :classification :target (or marked :self - fix the resolver instead, see this ns's own docstring):")
      (pprint/pprint bad-entries))
    (if problems?
      (do (println "\nFAIL") (System/exit 1))
      (println "\nPASS - every identity-shaped op/args field is a reviewed, legitimate :target reference."))))
