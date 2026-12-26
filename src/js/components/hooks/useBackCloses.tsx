import * as React from "react";

// The browser's back closes what covers the page before it leaves the page.
//
// While something is open there is one extra history entry, a copy of the
// current URL marked `athensOverlay`. Back pops that entry, which closes what
// was opened last. Closing it any other way takes the entry out again.
// The router never sees these pops: the URL does not change.

const MARK = "athensOverlay";

const layers: Array<() => void> = [];
let markedUrl = "";
// Pops caused by our own history.back().
let expected = 0;

// Navigations that came while such a pop was under way.
let waiting: Array<(onOverlay: boolean) => void> = [];

const isOverlayEntry = () => !!window.history.state?.[MARK];

/**
 * Calls `go` when the history can take a new page. `onOverlay` says that the
 * current entry is only there for something open. The new page takes its place:
 * back would land on the old page twice.
 */
export const leavePage = (go: (onOverlay: boolean) => void) => {
  // An entry on its way out must not be replaced: the page would go with it.
  if (expected) waiting.push(go);
  else go(isOverlayEntry());
};

/** Closes what was opened last over the page, if anything. */
export const uncoverPage = () => layers[layers.length - 1]?.();

/** Goes to the page before this one, past the entry of anything open. */
export const goBack = () => leavePage(onOverlay => window.history.go(onOverlay ? -2 : -1));

const arm = () => {
  // A pending pop would undo the push; the pop's handler arms again.
  if (expected || !layers.length || isOverlayEntry()) return;
  // Both entries show the same page, so there is no scrolling to restore between
  // them. Firefox would, and gives a closed drawer's position to the next one.
  window.history.scrollRestoration = "manual";
  window.history.pushState({ ...window.history.state, [MARK]: true }, "");
  markedUrl = window.location.href;
};

const onPop = (event: PopStateEvent) => {
  if (!isOverlayEntry()) window.history.scrollRestoration = "auto";
  if (expected) {
    expected--;
    event.stopImmediatePropagation();
    if (!expected) {
      const next = waiting;
      waiting = [];
      next.forEach(leavePage);
    }
    arm();
    return;
  }
  // Landing on a marked entry, or on another URL, is the router's business.
  if (!layers.length || isOverlayEntry() || window.location.href !== markedUrl) return;
  event.stopImmediatePropagation();
  const close = layers.pop();
  arm();
  close();
};

if (typeof window !== "undefined") {
  // A reload keeps the mark, but not what was open.
  if (isOverlayEntry()) window.history.replaceState({ ...window.history.state, [MARK]: false }, "");
  // Capture, to run before the router's listener.
  window.addEventListener("popstate", onPop, true);
}

/**
 * While `isOpen`, back calls `onClose` instead of leaving the page. Give
 * `routeKey` when what is open stays open across navigation.
 */
export const useBackCloses = (isOpen: boolean, onClose: () => void, routeKey?: string) => {
  const close = React.useRef(onClose);
  close.current = onClose;

  React.useEffect(() => {
    if (!isOpen) return;
    const layer = () => close.current();
    layers.push(layer);
    arm();
    return () => {
      const at = layers.indexOf(layer);
      // Already taken off: back closed it.
      if (at < 0) return;
      layers.splice(at, 1);
      if (!layers.length && isOverlayEntry()) {
        expected++;
        window.history.back();
      }
    };
  }, [isOpen, routeKey]);
};
