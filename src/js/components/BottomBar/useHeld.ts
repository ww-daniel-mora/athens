import * as React from 'react';

/** How long a finger rests on a button before it is held, in milliseconds. */
const LONG = 400;

/** Whether a finger is held on the element with `handlers`. Letting go of a held button does not press it. */
export const useHeld = () => {
  const [isHeld, setHeld] = React.useState(false);
  const timer = React.useRef<number>();
  const wasHeld = React.useRef(false);

  const letGo = () => {
    window.clearTimeout(timer.current);
    setHeld(false);
  };
  React.useEffect(() => () => window.clearTimeout(timer.current), []);

  const handlers = {
    onPointerDown: () => {
      wasHeld.current = false;
      window.clearTimeout(timer.current);
      timer.current = window.setTimeout(() => {
        wasHeld.current = true;
        setHeld(true);
      }, LONG);
    },
    onPointerUp: letGo,
    onPointerCancel: letGo,
    onPointerLeave: letGo,
    // The menu that a browser opens for a held finger.
    onContextMenu: (event: React.MouseEvent) => event.preventDefault(),
    onClickCapture: (event: React.MouseEvent) => {
      if (!wasHeld.current) return;
      wasHeld.current = false;
      event.stopPropagation();
    },
  };
  return { isHeld, handlers };
};
