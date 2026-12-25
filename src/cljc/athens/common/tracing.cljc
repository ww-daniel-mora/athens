(ns athens.common.tracing
  "Span/tracing helper, CLJS-only - the backend deliberately stays on
  clojure.tools.logging/SLF4J MDC for correlation (see
  docs/adr/0007-event-id-as-correlation-id.md), not a second logging or
  tracing stack, so `span` is a transparent no-op passthrough on :clj.

  On :cljs, wraps body in a Telemere trace! span (taoensso.telemere,
  already this codebase's :cljs logging backend, see
  athens.common.logging) - Telemere's own :default/console handler
  (auto-registered at namespace load) prints it with automatic run-time
  duration, and it also flows into athens.telemetry's breadcrumb buffer
  for free, since that handler has no :min-level filter. Each span is
  tagged with whatever :event/id is currently in flight (see
  athens.event-correlation), so console output and breadcrumb trails can
  be correlated with the rest of that operation's logging."
  #?(:cljs
     (:require
       [athens.event-correlation]
       [taoensso.telemere]))
  ;; Self-require-macros - matches athens.common.utils's own ns form
  ;; (which has an identical self-reference for its `log-time` macro).
  ;; Confirmed via a live shadow-cljs nREPL: without this, `span` is NOT
  ;; discoverable as a macro from other .cljc/.cljs files via a plain
  ;; :require, even though the macro itself is a bare, unconditional
  ;; defmacro (matching log-time's own shape) - this self-reference is
  ;; what registers it into shadow-cljs's cross-file macro-discovery graph.
  #?(:cljs
     (:require-macros
       [athens.common.tracing])))


;; A bare, unconditional defmacro (not wrapped in #?(:clj ...)) - matching
;; athens.common.utils/log-time's own shape, which is what makes a .cljc
;; macro in THIS project visible to CLJS callers via a plain :require, no
;; :require-macros needed at the call site (confirmed via
;; common_events/resolver/atomic.cljc's plain `[athens.common.utils :as
;; utils]` + `utils/log-time` usage). Which platform a given CALL SITE
;; compiles for is decided per-expansion via `&env` (populated with :ns
;; only when the CLJS analyzer is doing the expanding). Fully-qualified
;; symbols (not aliases) in the expansion, since the alias table declared
;; under the :cljs-only require above isn't reliably in scope wherever
;; this macro gets expanded from.
(defmacro span
  "Wraps body in a Telemere trace span when compiled for :cljs; a
  transparent passthrough when compiled for :clj. Returns body's value,
  like Telemere's own trace!."
  [id & body]
  (if (:ns &env)
    `(taoensso.telemere/trace! {:id       ~id
                                 :data     {:event-id (athens.event-correlation/current)}
                                 ;; By default a span also prints its code and
                                 ;; its result, which here is graph content.
                                 :run-form nil
                                 :run-val  nil
                                 :msg      nil}
       (do ~@body))
    `(do ~@body)))
