import { isTextField } from '../utils/isTextField';
import * as React from "react";
import getCaretCoordinates from "textarea-caret";

// Keeps what is being typed in clear of the on-screen keyboard.
//
// A browser does one of two things when the keyboard opens:
//
// - It resizes the layout viewport (`interactive-widget=resizes-content`, which
//   index.html asks for; Chrome and Firefox for Android both support it). The
//   app shell is --app-height tall, so it shrinks by itself and nothing is
//   covered: --keyboard-inset stays 0.
// - It only shrinks the visual viewport (both browsers' default, so also what a
//   version that ignores the key does). The keyboard then lies over the bottom
//   of the page: --keyboard-inset is the height of that strip, and theme.js
//   takes it off --app-height, which gives the same layout as above.
//
// Either way, `position: fixed; bottom: var(--keyboard-inset)` sits on top of
// the keyboard.

// Taller than any browser toolbar that slides in and out, shorter than any
// on-screen keyboard.
const KEYBOARD_MIN_HEIGHT = 100;

export const keyboardInset = () =>
  parseFloat(document.documentElement.style.getPropertyValue("--keyboard-inset")) || 0;

// What the editing or navigation bar takes off the bottom of the visible area.
export const bottomBarHeight = () =>
  document.querySelector<HTMLElement>(".bottom-bar")?.offsetHeight ?? 0;

export const scrollBehavior = (): ScrollBehavior =>
  window.matchMedia("(prefers-reduced-motion: reduce)").matches ? "auto" : "smooth";

/** The nearest box around `element` that has something to scroll, or null. */
export const scrollingAncestor = (element: Element) => {
  for (let el = element.parentElement; el; el = el.parentElement) {
    if (el.scrollHeight > el.clientHeight && /auto|scroll/.test(getComputedStyle(el).overflowY)) return el;
  }
  return null;
};

const scrollFocusedIntoView = (viewport: VisualViewport, behavior = scrollBehavior()) => {
  const element = document.activeElement;
  if (!isTextField(element)) return;

  const box = element.getBoundingClientRect();
  const height = viewport.height - bottomBarHeight();
  if (box.height <= height || !(element instanceof HTMLTextAreaElement)) {
    element.scrollIntoView({ behavior, block: "nearest", inline: "nearest" });
    return;
  }

  // A block too tall to show whole: keep the line with the caret in view.
  const caret = getCaretCoordinates(element, element.selectionEnd);
  const top = box.top + caret.top - element.scrollTop;
  const below = top + caret.height - (viewport.offsetTop + height);
  const above = top - viewport.offsetTop;
  const delta = below > 0 ? below : Math.min(above, 0);
  if (delta) scrollingAncestor(element)?.scrollBy({ top: delta, behavior });
};

/** Whether some of the focused field can be seen above the keyboard and the bar. */
export const isFocusedFieldInView = () => {
  const box = document.activeElement?.getBoundingClientRect();
  const viewport = window.visualViewport;
  if (!box || !viewport) return false;
  return box.bottom > viewport.offsetTop
    && box.top < viewport.offsetTop + viewport.height - bottomBarHeight();
};

/** Scrolls the focused field back into view, after content has moved it. */
export const revealFocusedField = (behavior?: ScrollBehavior) => {
  if (window.visualViewport) scrollFocusedIntoView(window.visualViewport, behavior);
};

/**
 * Writes --keyboard-inset on the root element and, when the keyboard takes
 * room away, scrolls the focused field back into view. Mount it once.
 */
export const useVisualViewport = () => {
  React.useEffect(() => {
    const viewport = window.visualViewport;
    if (!viewport) return;
    const root = document.documentElement;

    // As tall as the box that `position: fixed` elements are placed in, so the
    // inset is in the coordinates of whatever docks on it. It follows the
    // address bar, which `documentElement.clientHeight` does not.
    const probe = document.createElement("div");
    probe.setAttribute("aria-hidden", "true");
    probe.style.cssText = "position:fixed;top:0;bottom:0;left:0;width:0;visibility:hidden;pointer-events:none";
    document.body.appendChild(probe);

    let previous: { width: number, height: number, tallest: number } | null = null;

    const update = () => {
      const layoutHeight = probe.getBoundingClientRect().height;
      // Times the scale: pinch zoom shrinks the visual viewport too, but the
      // page still has all of its room.
      const height = viewport.height * viewport.scale;
      const width = viewport.width * viewport.scale;

      const taken = layoutHeight - height;
      // offsetTop: the browser may have panned the visual viewport down
      // towards the focused field, and then less of the bottom is covered.
      const covered = Math.min(Math.max(layoutHeight - viewport.offsetTop - viewport.height, 0), taken);
      const inset = taken > KEYBOARD_MIN_HEIGHT ? Math.round(covered) : 0;
      root.style.setProperty("--keyboard-inset", `${inset}px`);

      // A new width is a rotation or a window resize, not a keyboard.
      const sameWidth = previous !== null && Math.abs(width - previous.width) < 2;
      const tallest = sameWidth ? Math.max(previous.tallest, height) : height;
      // Only when room was lost, so that panning never scrolls anything. With a
      // resized layout viewport there is no inset to go by; a window losing
      // height is taken for a keyboard on touch devices only.
      if (sameWidth
        && height < previous.height - 1
        && tallest - height > KEYBOARD_MIN_HEIGHT
        && (inset > 0 || window.matchMedia("(pointer: coarse)").matches)) {
        scrollFocusedIntoView(viewport);
      }
      previous = { width, height, tallest };
    };

    update();
    viewport.addEventListener("resize", update);
    viewport.addEventListener("scroll", update);
    window.addEventListener("resize", update);
    return () => {
      viewport.removeEventListener("resize", update);
      viewport.removeEventListener("scroll", update);
      window.removeEventListener("resize", update);
      probe.remove();
      root.style.removeProperty("--keyboard-inset");
    };
  }, []);
};
