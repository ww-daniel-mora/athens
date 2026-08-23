(ns athens.types.core
  "Athens Block/Entity Types")


(defprotocol BlockTypeProtocol
  "Block/Entity Type Protocol for rendering aspects"

  (text-view
    [this block-data attr]
    "Renders Block/Entity Type as textual representation.
     Recursively resolves references and all.")

  (inline-ref-view
    [this block-data attr ref-uid uid callbacks with-breadcrumb?]
    "Render Block/Entity Type as inline reference")

  (outline-view
    [this block-data callbacks]
    "Render Block/Entity Type as outline representation")

  (supported-transclusion-scopes
    [this]
    "Returns a set of supported `transclusion-scopes`")

  (transclusion-view
    [this block-el block-uid callback transclusion-scope]
    "Render Block/Entity Type as transclusion")

  (zoomed-in-view
    [this block-data callbacks]
    "Render Block/Entity Type as zoomed in")

  (supported-breadcrumb-styles
    [this]
    "Returns a set of supported `breadcrumb-styles`")

  (breadcrumbs-view
    [this block-data callbacks breadcrumb-style]
    "Render Block/Entity Type as breadcrumbs")

  (card-view
    [this uid context]
    "Render Block/Entity Type as a compact card, e.g. for a kanban board -
     title plus a curated metadata summary, not the full outline. Callers
     (board/kanban.cljs, query/kanban.cljs) own the shared card shell
     (drag handle, hover/drag-over styling, open-in-sidebar action); this
     method returns only the inner title+metadata content, keeping density-
     specific presentation out of every caller. `context` is a map for
     caller-supplied display hints - currently just :hide-property, a
     property key (e.g. the board's current group-by column) that
     shouldn't also appear in a generic property listing."))
