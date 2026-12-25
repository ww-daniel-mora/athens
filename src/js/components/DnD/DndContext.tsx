import React, { useState } from "react";
import { DndContext } from "@dnd-kit/core";
import { useDragSensors } from "./useDragSensors";

// DndContext needs a function component, which ClojureScript components are not.
export const DragAndDropContext = (props) => {
  const {children, ...rest} = props
  const sensors = useDragSensors({ mouseDistance: 8, keyboard: false });
  return (
    <DndContext
      sensors={sensors}
      {...rest}
    >
      {children}
    </DndContext>
  );
};
