import * as React from "react";
import { useBackCloses } from "../hooks/useBackCloses";
import { LayoutContext } from "./useLayoutState";

/**
 * On a narrow screen, back closes the dialog this sits beside. From `md` up
 * history is left alone.
 */
export const BackCloses = ({ open, onClose }: { open: boolean, onClose: () => void }) => {
  // Dialogs can also be mounted outside a layout, as in stories.
  const isNarrowViewport = !!React.useContext(LayoutContext)?.isNarrowViewport;
  useBackCloses(isNarrowViewport && open, onClose);
  return null;
};
