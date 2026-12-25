import * as React from "react";
import { useBackCloses } from "../hooks/useBackCloses";
import { LayoutContext } from "./useLayoutState";

/**
 * On a narrow screen, back closes the dialog this sits beside. From `md` up
 * history is left alone.
 */
export const BackCloses = ({ open, onClose }: { open: boolean, onClose: () => void }) => {
  const { isNarrowViewport } = React.useContext(LayoutContext);
  useBackCloses(isNarrowViewport && open, onClose);
  return null;
};
