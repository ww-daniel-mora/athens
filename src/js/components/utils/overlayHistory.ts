// The browser's back closes what covers the page before it leaves the page.
//
// While something is open there is one extra history entry, a copy of the
// current URL marked `athensOverlay`. Back pops that entry, which closes what
// was opened last. Closing it any other way takes the entry out again.
// The router never sees these pops: the URL does not change.
//
// Going to a page closes what covers it, except what `staysOpen`, so whoever
// navigates need not know what is open. All of this holds below `md`: `useBackCloses`
// puts nothing on the list on a wider screen, where whoever opens something also
// closes it.

const MARK = "athensOverlay";

type Layer = { close: () => void, staysOpen: boolean };

const layers: Layer[] = [];
let markedUrl = "";
// Pops caused by our own history.back().
let expected = 0;

// Navigations that came while such a pop was under way.
let waiting: Array<(onOverlay: boolean) => void> = [];

const isOverlayEntry = () => !!window.history.state?.[MARK];

const closing = () => layers.filter(layer => !layer.staysOpen);

/**
 * Calls `go` when the history can take a new page, and closes what is open.
 * `onOverlay` says that the current entry is only there for something open. The
 * new page takes its place: back would land on the old page twice.
 */
export const leavePage = (go: (onOverlay: boolean) => void) => {
  // An entry on its way out must not be replaced: the page would go with it.
  if (expected) {
    waiting.push(go);
    return;
  }
  go(isOverlayEntry());
  const open = closing();
  // Off the list first: their entry has gone, and closing must not take one out.
  layers.splice(0, layers.length, ...layers.filter(layer => layer.staysOpen));
  open.forEach(layer => layer.close());
};

/** Closes what covers the page, for a link to the page that is there already. */
export const uncoverPage = () => closing().forEach(layer => layer.close());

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
  const { close } = layers.pop();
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
 * Puts something open on top. Back calls `close`, and so does going to a page
 * unless it `staysOpen`. Returns a function that takes it off again.
 */
export const coverPage = (close: () => void, staysOpen = false) => {
  const layer = { close, staysOpen };
  layers.push(layer);
  arm();
  return () => {
    const at = layers.indexOf(layer);
    // Already taken off: back closed it.
    if (at < 0) return;
    layers.splice(at, 1);
    // A pending pop takes the entry out already; a second would leave the page.
    if (!layers.length && !expected && isOverlayEntry()) {
      expected++;
      window.history.back();
    }
  };
};
