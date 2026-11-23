(ns athens.types.dispatcher
  (:require
    [athens.types.user-types.db :as types-db]))


(defn if-not-disabled
  [block-type feature-flags]
  (let [type->ff {"[[athens/task]]" :tasks
                  "[[athens/query]]" :queries}]
    (cond
      ;; A real task's own :block/string is deliberately blank (see
      ;; athens.types.tasks.handlers/convert-block-to-task!) - the plain
      ;; :default renderer that a bare nil/false would fall through to
      ;; only ever reads :block/string, so a converted task would just
      ;; disappear with the flag off, confirmed live. Route it to a
      ;; dedicated sentinel key instead, so it can render a real
      ;; flag-off-appropriate fallback (see
      ;; athens.types.tasks.view.legacy) that reads the task's actual
      ;; properties rather than relying on :block/string ever being kept
      ;; in sync again - re-syncing it was tried before and is exactly
      ;; what reintroduced a real double-render bug (a stale string
      ;; rendering its own second, old-style checkbox alongside the real
      ;; task UI once the flag was back on).
      (and (= block-type "[[athens/task]]") (not (feature-flags :tasks)))
      "[[athens/task]]-legacy"

      (type->ff block-type)
      (and (feature-flags (type->ff block-type)) block-type)

      :else
      block-type)))


(defn block-type->protocol-k
  "Renderer key for an :entity/type value. An instance of a user-defined
  type (ADR-0008) gets :athens/typed; checked reactively, so a block
  re-renders when its type page becomes (or stops being) a type."
  [block-type ff]
  (if (types-db/typed-entity? block-type)
    :athens/typed
    (if-not-disabled block-type ff)))


(defmulti block-type->protocol
  "Returns `BlockTypeProtocol` to be used for rendering based on k.
  Use block-type->protocol-k to compute k, and pass it as metadata to reagent components that
  use the renderer as an argument (e.g. `^{:key renderer-k} [some-comp renderer ...]`) to make them reactive.
  Clojure multimethods are always the same fn (this one) independently of what method will be dispatched.
  Thus Reagent/React components will not re-render because the comp arguments did not change.
  Setting the key metadata is a workaround for this problem, see https://stackoverflow.com/a/33461346/2116927"
  (fn [k _args-map]
    k))
