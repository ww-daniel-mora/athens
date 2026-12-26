import { useBackCloses } from "../hooks/useBackCloses";

/** `useBackCloses` as an element, for a dialog that ClojureScript renders. */
export const BackCloses = ({ open, onClose }: { open: boolean, onClose: () => void }) => {
  useBackCloses(open, onClose);
  return null;
};
