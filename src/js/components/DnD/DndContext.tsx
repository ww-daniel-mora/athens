import React, { useState } from "react";
import {
  DndContext,
  DragOverlay,
  closestCenter,
  // KeyboardSensor,
  PointerSensor,
  TouchSensor,
  useSensor,
  useSensors,
  closestCorners
} from "@dnd-kit/core";
import {
  arrayMove,
  SortableContext,
  sortableKeyboardCoordinates,
  verticalListSortingStrategy
} from "@dnd-kit/sortable";

// create this tiny wrapper around @dnd-kit/core's DnDContext because needs to be a function components
// and cljs components do not use function components normally without some additional ceremony
//
// Sortable.tsx spreads dnd-kit's own pointer listeners onto a card's whole
// root div (drag handle == the card itself, not a dedicated grip), so a
// bare PointerSensor with no activationConstraint grabs every touch on
// first movement - a horizontal swipe meant to scroll the board becomes a
// stray card drag instead (reported live: cards visually detaching/
// rendering wrong as they're "dragged" off-column while scrolling), and
// since browsers don't synthesize a click after a touchmove, any tap
// (a card, the open-in-sidebar icon) stops firing at all. distance/delay
// constraints are dnd-kit's own documented fix for exactly this ambiguity:
// PointerSensor's small distance threshold keeps mouse dragging snappy;
// TouchSensor's delay+tolerance is the standard "hold still to start a
// drag, a quick swipe scrolls instead" touch pattern - a swipe exceeding
// `tolerance` before `delay` elapses cancels the drag attempt and lets the
// native scroll/tap through untouched.
export const DragAndDropContext = (props) => {
  const {children, ...rest} = props
  const sensors = useSensors(
    useSensor(PointerSensor, {
      activationConstraint: { distance: 8 },
    }),
    useSensor(TouchSensor, {
      activationConstraint: { delay: 250, tolerance: 5 },
    }),
  );
  return (
    <DndContext
      sensors={sensors}
      {...rest}
    >
      {children}
    </DndContext>
  );
};
