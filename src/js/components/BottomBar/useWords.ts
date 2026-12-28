import * as React from 'react';

const KNOWN = 'athens.navigation-words-known';
/** How far a finger moves up or down before it is a swipe. */
const SWIPE = 16;

const known = () => {
  try { return localStorage.getItem(KNOWN) !== null; } catch { return true; }
};
const remember = () => {
  try { localStorage.setItem(KNOWN, 'true'); } catch { /* Storage is off. */ }
};

/**
 * Whether the bar shows words with its icons. The button and a swipe change it, and any
 * other press closes them. On a device that is new to Athens the words are there from the
 * start, and stay until someone closes them with the button or a swipe.
 */
export const useWords = () => {
  const bar = React.useRef<HTMLDivElement>(null);
  const [isKnown, setKnown] = React.useState(known);
  const [word, setWord] = React.useState(!isKnown);
  const from = React.useRef<number | null>(null);
  const swiped = React.useRef(false);

  const show = (next: boolean) => {
    if (!next) {
      remember();
      setKnown(true);
    }
    setWord(next);
  };

  React.useEffect(() => {
    if (!word || !isKnown) return undefined;
    const close = (e: Event) => {
      if (!bar.current?.contains(e.target as Node)) setWord(false);
    };
    const onKey = (e: KeyboardEvent) => e.key === 'Escape' && setWord(false);
    document.addEventListener('pointerdown', close, true);
    document.addEventListener('keydown', onKey);
    return () => {
      document.removeEventListener('pointerdown', close, true);
      document.removeEventListener('keydown', onKey);
    };
  }, [word, isKnown]);

  const handlers = {
    onPointerDown: (e: React.PointerEvent) => {
      from.current = e.clientY;
      swiped.current = false;
    },
    onPointerMove: (e: React.PointerEvent) => {
      if (from.current === null || Math.abs(e.clientY - from.current) < SWIPE) return;
      show(e.clientY < from.current);
      swiped.current = true;
      from.current = null;
    },
    onPointerUp: () => { from.current = null; },
    onPointerCancel: () => { from.current = null; },
    // The press that ends a swipe is not one of a button.
    onClickCapture: (e: React.MouseEvent) => {
      if (!swiped.current) return;
      swiped.current = false;
      e.stopPropagation();
    },
    // After the button did its work.
    onClick: (e: React.MouseEvent) => {
      if (isKnown && word && !(e.target as Element).closest('[aria-expanded]')) setWord(false);
    },
  };

  return { bar, word, stay: !isKnown, toggle: () => show(!word), handlers };
};
