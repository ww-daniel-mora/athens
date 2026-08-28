import React from "react";
import { useSortable } from "@dnd-kit/sortable";
import { CSS } from "@dnd-kit/utilities";

// Default shape (no `handle` prop, still what every card uses): the
// whole root is the drag handle - attributes/listeners spread directly
// onto the outer div, children rendered as-is.
//
// `handle` mode (opt-in): setNodeRef/transform/transition still apply to
// the outer root (so the whole item visually slides during a reorder),
// but the drag only activates from `handle` (a separate element built by
// the caller) via dnd-kit's own setActivatorNodeRef escape hatch - cloned
// in here with the activator ref + attributes + listeners attached, then
// handed to `children` (a render-prop function, same idiom Droppable.tsx
// already uses for `isOver`) so the caller can place it anywhere in the
// tree it wants, not just as the outer root - e.g. a column's header,
// nested inside a KanbanColumn that itself needs to keep its own visual
// shell as the true root.
export function Sortable(props) {
  const {
    attributes,
    listeners,
    setNodeRef,
    setActivatorNodeRef,
    transform,
    transition,
    isDragging
  } = useSortable({ id: props.id });

  const style = {
    transform: CSS.Transform.toString(transform),
    transition
  };

  if (props.handle) {
    const activatedHandle = React.cloneElement(props.handle, {
      ref: setActivatorNodeRef,
      ...attributes,
      ...listeners
    });
    // isDragging passed through so the caller can ghost/dim the original
    // slot in place - the handle-mode caller (a column) also renders a
    // DragOverlay clone elsewhere, same "ghosted original + floating
    // clone follows the cursor" split every dnd-kit sortable demo uses.
    return <div ref={setNodeRef} style={style}>{props.children(activatedHandle, isDragging)}</div>;
  }

  return (
    <div ref={setNodeRef} style={style} {...attributes} {...listeners}>
      {props.children}
    </div>
  );
}
