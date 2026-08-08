(ns athens.self-hosted.web.api-v1.schema
  "HTTP-specific malli schemas for /api/v1 - request/response shapes that
  don't already exist anywhere, since athens.common-events.graph.schema
  describes the WS event/op *protocol* (validated there, at the WS
  boundary), not HTTP resource bodies.

  POST /api/v1/ops is the deliberate exception: its body schema is
  athens.common-events.graph.schema/atomic-op, reused directly rather
  than redeclared - that endpoint's entire reason for existing is
  accepting the *same* op vocabulary the WS protocol already speaks, so
  reusing its schema isn't a shortcut, it's the point (see the plan's
  'single vocabulary, two transports' framing).

  Response shapes for the read endpoints are left loose ([:map] with an
  open, `any?`-valued rest) rather than exhaustively modeling the
  recursive internal-representation tree shape - that's a real,
  arbitrarily-nested structure (see common-db/get-internal-
  representation), and a fully precise malli schema for it is a
  separate, self-contained piece of work, not a blocker for a working
  OpenAPI spec and working request-side validation, which is what this
  phase is about."
  (:require
    [athens.common-events.graph.schema :as graph-schema]))


(def ops-body
  "Reused, not redeclared - see namespace docstring."
  graph-schema/atomic-op)

(def error-response
  [:map [:error :string]])

(def uid-path
  [:map [:uid :string]])

(def title-path
  [:map [:title :string]])

(def document
  "Loose shape for an internal-representation page/block document - see
  this namespace's docstring for why it isn't fully typed yet."
  [:map-of :keyword :any])
