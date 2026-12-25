import { KeyboardSensor, MouseSensor, TouchSensor, useSensor, useSensors } from "@dnd-kit/core";
import { sortableKeyboardCoordinates } from "@dnd-kit/sortable";

// How every drag starts. Mouse and touch have a sensor each: a PointerSensor
// gets a touch first, and the browser takes the first movement as a scroll and
// cancels the pointer. A finger holds still before a drag starts; moving sooner
// scrolls.
//
// Draggables spread dnd-kit's listeners, so a control inside one that must not
// start a drag stops both `mousedown` and `touchstart`.
export const useDragSensors = ({ mouseDistance, keyboard }: { mouseDistance: number, keyboard: boolean }) => {
  const mouse = useSensor(MouseSensor, { activationConstraint: { distance: mouseDistance } });
  const touch = useSensor(TouchSensor, { activationConstraint: { delay: 250, tolerance: 5 } });
  const keys = useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates });
  return useSensors(mouse, touch, keyboard ? keys : null);
};
