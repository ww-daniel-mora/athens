(ns athens.features.block-types.core
  "How each type of block is drawn. A type is the `:entity/type` of a block.

  Give `register!` a way to draw a type, and ask `renderer-for` how to draw a
  block. A way to draw is a map:

  - `:renderer`: a function of a context map that returns a `BlockTypeProtocol`.
    The context has `:linked-ref-data` for a block in a list of references.
  - `:switch`: the feature flag that can turn this way off. Optional.
  - `:matches?`: a function of an `:entity/type` value that is not nil, for a way that draws types
    that no name lists. Optional. A view follows what it reads.
  - `:slots`: a function of an `:entity/type` value that returns the names of the
    properties that the drawn block shows itself. Optional. A view follows what it
    reads.

  The way named `:default` draws the plain block."
  (:require
    [re-frame.core :as rf]))


(defprotocol BlockTypeProtocol
  "What a type of block can draw. `renderer-for` returns one of these."

  (text-view
    [this block-data attr]
    "Returns the block as text, with each reference resolved.")

  (inline-ref-view
    [this block-data attr ref-uid uid callbacks with-breadcrumb?]
    "Draws a reference to the block inside a text.")

  (outline-view
    [this block-data callbacks]
    "Draws the block in an outline.")

  (supported-transclusion-scopes
    [this]
    "Returns the set of scopes that `transclusion-view` takes.")

  (transclusion-view
    [this block-el block-uid callback transclusion-scope]
    "Draws the block embedded in another one.")

  (zoomed-in-view
    [this block-data callbacks]
    "Draws the block as the head of its own page.")

  (supported-breadcrumb-styles
    [this]
    "Returns the set of styles that `breadcrumbs-view` takes.")

  (breadcrumbs-view
    [this block-data callbacks breadcrumb-style]
    "Draws the block in a path of breadcrumbs.")

  (card-view
    [this uid context]
    "Draws what is on the card of the block, such as on a board. `context` can have
     `:hide-property`, the name of a property that the card leaves out. Returns nil
     when the type has no card of its own, and the caller then draws one."))


;; By name, the way to draw it.
(defonce ^:private ways (atom {}))


(defn register!
  "Adds a way to draw a type, and the switch that can turn it off. `type` is an
  `:entity/type` value, `:default`, or a name of your own for a way with
  `:matches?`. A way that has the same name is replaced."
  [type way]
  (swap! ways assoc type way)
  nil)


(defn- named
  "The name of the way that draws `entity-type`, before any switch."
  [entity-type]
  (when (some? entity-type)
    (or (some (fn [[type {:keys [matches?]}]]
                (when (and matches? (matches? entity-type))
                  type))
              @ways)
        entity-type)))


(defn renderer-for
  "Returns how to draw a block whose `:entity/type` is `entity-type`, which can be
  nil. It is the plain block without a type, when the type is unknown and when it
  is turned off. The answer has these keys:

  - `:renderer`: a `BlockTypeProtocol`.
  - `:key`: a value that changes when another way draws the block. Give it to the
    component as its `:key`, so that React draws it again.
  - `:slots`: the names of the properties that the block shows itself, so that
    nobody draws them again. Nil when the way that draws it names none.

  `context` goes to the renderer. A way with `:matches?` comes before the names.
  Call this where a view follows what it reads."
  ([entity-type]
   (renderer-for entity-type {}))
  ([entity-type context]
   (let [named (named entity-type)
         way   (get @ways named)
         off?  (when-let [switch (:switch way)]
                 (not (get @(rf/subscribe [:feature-flags]) switch)))
         way   (when-not off? way)]
     {:key      (when-not off? named)
      :renderer (when-let [renderer (:renderer (or way (get @ways :default)))]
                  (renderer context))
      :slots    (when-let [slots (:slots way)]
                  (slots entity-type))})))
