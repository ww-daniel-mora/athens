(ns athens.self-hosted.identity-surface-test
  "Enforces IDENTITY_SURFACE.edn as part of the normal JVM test suite, the
  same discipline auth_surface_test.clj already applies to route
  authentication - see athens.self-hosted.identity-surface's own
  docstring for the incident history this exists to prevent a repeat of."
  (:require
    [athens.self-hosted.identity-surface :as identity-surface]
    [clojure.test                        :as t :refer [deftest is testing]]))


(deftest no-drift-between-source-and-registry
  (testing "every identity-shaped atomic op/args field discovered in the
            live schema has a matching IDENTITY_SURFACE.edn entry, and
            vice versa - catches both a new, unclassified field (the
            forbidden self-attribution shape) and a stale entry for a
            field that no longer exists"
    (let [{:keys [undocumented stale]} (identity-surface/diff)]
      (is (empty? undocumented)
          (str "identity-shaped field(s) with no IDENTITY_SURFACE.edn entry - "
               "classify them (usually :target; if it's actually a self-attribution "
               "claim, fix the resolver instead, see the namespace docstring): "
               (pr-str undocumented)))
      (is (empty? stale)
          (str "IDENTITY_SURFACE.edn entry(ies) have no matching field in source (stale, remove them): "
               (pr-str stale))))))


(deftest every-entry-is-classified-target
  (testing "no registry entry is missing :classification :target, and none
            is marked :self - a :self entry would mean a real
            forged-attribution field was documented as accepted instead
            of fixed (see the namespace docstring's :self case)"
    (let [bad (identity-surface/unclassified-or-self)]
      (is (empty? bad)
          (str "entry(ies) not classified :target: " (pr-str bad))))))
