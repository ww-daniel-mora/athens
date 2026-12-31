// The browser's back closes what covers the page before it leaves the page.
//
// Each thing that opens adds a history entry for itself: a copy of the current
// URL, marked with how many such entries there are up to it. Back pops one, which
// closes what was opened last. Closing it any other way takes the entry out again.
// The router never sees these pops: the URL does not change.
//
// An entry has to be added by the tap that opens something. Chrome's back button
// skips the entries of a page that adds them by itself.
//
// Going to a page closes what covers it, so whoever navigates need not know what
// is open. All of this holds below `md`: `useBackCloses` puts nothing on the list on a
// wider screen, where whoever opens something also closes it.

const MARK = "athensOverlay";

type Layer = { close: () => void, hasEntry: boolean };

const layers: Layer[] = [];
let markedUrl = "";
// Our own step back is under way: the browser takes it in its own time.
let stepping = false;

// Navigations that came while such a step was under way.
let waiting: Array<(onOverlay: boolean) => void> = [];

// Set while the entry of something that has closed is still there.
let spareTimer: number | undefined;

/** Says that no entry of something closed is left. */
const noSpareLeft = () => {
  window.clearTimeout(spareTimer);
  spareTimer = undefined;
};

/** How many marked entries there are up to the current one, with it. */
const marked = (): number => window.history.state?.[MARK] || 0;

const withEntry = () => layers.filter(layer => layer.hasEntry);

/**
 * An embedded page adds entries of its own to the tab's history. `history.go`
 * counts those too, and tells this page nothing when it lands on one.
 */
const stepBack = (entries: number) => {
  stepping = true;
  const { navigation } = window;
  if (!navigation) {
    window.history.go(-entries);
    return;
  }
  navigation.traverseTo(navigation.entries()[navigation.currentEntry!.index - entries].key);
};

/**
 * Calls `go` when the history can take a new page, and closes what is open.
 * `onOverlay` says that the current entry is only there for something open. The
 * new page takes its place: back would land on the old page twice.
 */
export const leavePage = (go: (onOverlay: boolean) => void) => {
  // An entry on its way out must not be replaced: the page would go with it.
  if (!stepping && marked() > 1) stepBack(marked() - 1);
  if (stepping) {
    waiting.push(go);
    return;
  }
  // Off the list first: their entry goes, and closing must not take one out. `go` can close
  // them too, as leaving Athens does.
  const open = layers.splice(0);
  noSpareLeft();
  go(marked() > 0);
  open.forEach(layer => layer.close());
};

/** Closes what covers the page, for a link to the page that is there already. */
export const uncoverPage = () => [...layers].forEach(layer => layer.close());

/** Goes to the page before this one, if there is one. */
export const goBack = () => {
  // On its own: with no page before this one the browser would do neither.
  if (!stepping && marked()) stepBack(marked());
  leavePage(() => window.history.go(-1));
};

const addEntry = (layer: Layer) => {
  layer.hasEntry = true;
  markedUrl = window.location.href;
  // The entry of something that has just closed can do.
  if (marked() >= withEntry().length) {
    if (marked() === withEntry().length) noSpareLeft();
    return;
  }
  // Both entries show the same page, so there is no scrolling to restore between
  // them. Firefox would, and gives a closed drawer's position to the next one.
  window.history.scrollRestoration = "manual";
  window.history.pushState({ ...window.history.state, [MARK]: marked() + 1 }, "");
};

/** Takes out the entries that nothing open needs. */
const takeOutSpare = () => {
  const spare = marked() - withEntry().length;
  if (!stepping && spare > 0) stepBack(spare);
};

/**
 * What closes often opens something else, such as an entry of the menu, and an event draws
 * that some frames later. So the entry stays for a moment, to be taken over. Taken out and
 * added again, there would be none in between, and back would not close what just opened.
 * Back in that moment goes on to what is under the entry, so how long it lasts does not show.
 */
const takeOutSpareSoon = () => {
  noSpareLeft();
  spareTimer = window.setTimeout(() => {
    noSpareLeft();
    takeOutSpare();
  }, 300);
};

const onPop = (event: PopStateEvent) => {
  if (!marked()) window.history.scrollRestoration = "auto";
  if (stepping) {
    stepping = false;
    event.stopImmediatePropagation();
    const next = waiting;
    waiting = [];
    next.forEach(leavePage);
    if (next.length) return;
    layers.filter(layer => !layer.hasEntry).forEach(addEntry);
    takeOutSpare();
    return;
  }
  if (window.location.href !== markedUrl) {
    // Another page: the router's business.
    layers.forEach(layer => { layer.hasEntry = false; });
    return;
  }
  const popped = withEntry().slice(marked());
  if (!popped.length) {
    if (spareTimer !== undefined && marked() === withEntry().length) {
      // Back, over the entry of something closed: that one was not what back was for.
      event.stopImmediatePropagation();
      window.history.back();
      return;
    }
    // Forward, to the entry of something closed.
    takeOutSpare();
    return;
  }
  event.stopImmediatePropagation();
  popped.reverse().forEach(layer => {
    layers.splice(layers.indexOf(layer), 1);
    layer.close();
  });
};

if (typeof window !== "undefined") {
  // A reload keeps the mark, but not what was open.
  if (marked()) window.history.replaceState({ ...window.history.state, [MARK]: 0 }, "");
  // Capture, to run before the router's listener.
  window.addEventListener("popstate", onPop, true);
}

/**
 * Puts something open on top. Back calls `close`, and so does going to a page.
 * Returns a function that takes it off again.
 */
export const coverPage = (close: () => void) => {
  const layer = { close, hasEntry: false };
  layers.push(layer);
  // Else the end of the step adds it.
  if (!stepping) addEntry(layer);
  return () => {
    const at = layers.indexOf(layer);
    // Already taken off: back closed it.
    if (at < 0) return;
    layers.splice(at, 1);
    takeOutSpareSoon();
  };
};
