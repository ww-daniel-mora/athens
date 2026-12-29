import * as React from "react";
import { VStack, Portal } from "@chakra-ui/react";
import {
  DndContext,
  closestCenter,
  DragOverlay
} from "@dnd-kit/core";
import {
  SortableContext,
  verticalListSortingStrategy,
  arrayMove
} from "@dnd-kit/sortable";
import { Item, ItemDragOverlay } from "./Item";
import { useDragSensors } from "@/DnD/useDragSensors";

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

  const sensors = useDragSensors({ mouseDistance: 15, keyboard: true });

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
      const oldIndex = items.indexOf(active.id);
      const newIndex = items.indexOf(over.id);
      setItems(arrayMove(items, oldIndex, newIndex));
      onUpdateItemsOrder(oldIndex, newIndex);
    }
  };

  return (
    <DndContext
      sensors={sensors}
      collisionDetection={closestCenter}
      onDragEnd={handleDragEnd}
      onDragStart={handleDragStart}
    >
      <VStack gap={0.5} px="var(--menu-gutter)" py={2} align="stretch" {...rest}>
        <SortableContext strategy={verticalListSortingStrategy} items={items}>
          {items.map(item => <Item
            onClick={(e) => onOpenItem(e, item)}
            data-active={item[1] === currentPageName || undefined}
            aria-current={item[1] === currentPageName ? 'page' : undefined}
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
