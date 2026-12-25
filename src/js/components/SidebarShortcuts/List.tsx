import * as React from "react";
import { VStack, Portal } from "@chakra-ui/react";
import {
  DndContext,
  useSensors,
  closestCenter,
  KeyboardSensor,
  MouseSensor,
  TouchSensor,
  DragOverlay,
  useSensor
} from "@dnd-kit/core";
import {
  SortableContext,
  verticalListSortingStrategy,
  sortableKeyboardCoordinates,
  arrayMove
} from "@dnd-kit/sortable";
import { Item, ItemDragOverlay } from "./Item";

// configuration
// Separate sensors for mouse and touch, as in DnD/DndContext.tsx. With a lone
// PointerSensor a touch drag never reorders: the browser takes the first
// movement as a scroll of the sidebar and cancels the pointer. Touch has to
// hold still first; moving sooner scrolls as usual.
const mouseActivation = {
  distance: 15,
}
const touchActivation = {
  delay: 250,
  tolerance: 5,
}


export const List = (props) => {
  const {
    items: outerItems,
    children,
    currentPageName,
    onUpdateItemsOrder,
    onOpenItem,
    ...rest
  } = props;

  // Maintain an internal list of items for proper animation
  const [items, setItems] = React.useState(outerItems);
  const [activeId, setActiveId] = React.useState(null);

  React.useEffect(() => {
    setItems(outerItems)
  }, [outerItems])

  const sensors = useSensors(
    useSensor(MouseSensor, { activationConstraint: mouseActivation }),
    useSensor(TouchSensor, { activationConstraint: touchActivation }),
    useSensor(KeyboardSensor, {
      coordinateGetter: sortableKeyboardCoordinates
    })
  );

  const handleDragStart = (e) => {
    setActiveId(e.active.id);
  };

  const handleDragEnd = (e) => {
    const { active, over } = e;
    setActiveId(null);

    // A pointer can be released outside every droppable (especially on touch
    // and during automated drags). dnd-kit represents that as a null `over`;
    // cancelling the sort preserves the existing order.
    if (!over) return;

    if (active.id !== over.id) {
      setItems((items) => {
        const oldIndex = items.indexOf(active.id);
        const newIndex = items.indexOf(over.id);
        onUpdateItemsOrder(oldIndex, newIndex);
        return arrayMove(items, oldIndex, newIndex);
      });
    }
  };

  return (
    <DndContext
      sensors={sensors}
      collisionDetection={closestCenter}
      onDragEnd={handleDragEnd}
      onDragStart={handleDragStart}
    >
      <VStack gap={0.5} pl={3} align="stretch" overflowX="hidden" {...rest}>
        <SortableContext strategy={verticalListSortingStrategy} items={items}>
          {items.map(item => <Item
            onClick={(e) => onOpenItem(e, item)}
            isActive={item[1] === currentPageName}
            key={item}
            id={item}></Item>)}
        </SortableContext>
      </VStack>

      <Portal>
        <DragOverlay>
          {activeId ? <ItemDragOverlay key={activeId} id={activeId} /> : null}
        </DragOverlay>
      </Portal>
    </DndContext>
  );
};
