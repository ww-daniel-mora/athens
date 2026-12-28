import { placeOf } from './placeOf';

export interface MarkedWords {
  /** The words as they are in the block. */
  said: string;
  /** About where they are in its text. */
  at: number;
  picked: boolean;
}

const PICKED = 'link-offer-picked';
const OTHER = 'link-offer-other';
const COPIED = [
  'fontFamily', 'fontSize', 'fontWeight', 'fontStyle', 'fontFeatureSettings', 'fontVariationSettings', 'fontKerning',
  'letterSpacing', 'wordSpacing', 'lineHeight', 'textIndent', 'textTransform', 'tabSize', 'wordBreak', 'overflowWrap',
  'paddingTop', 'paddingRight', 'paddingBottom', 'paddingLeft', 'direction',
] as const;

const rangeOf = (node: Text, start: number, end: number) => {
  const range = document.createRange();
  range.setStart(node, start);
  range.setEnd(node, end);
  return range;
};

/** The words in the text that the block shows, over as many elements as they take. */
const shownRange = (shown: Element, { said, at }: MarkedWords) => {
  const start = placeOf(shown.textContent ?? '', said, at);
  if (start < 0) return null;
  const range = document.createRange();
  const walker = document.createTreeWalker(shown, NodeFilter.SHOW_TEXT);
  let before = 0;
  for (let node = walker.nextNode() as Text | null; node; node = walker.nextNode() as Text | null) {
    const after = before + node.length;
    if (before <= start && start < after) range.setStart(node, start - before);
    if (before < start + said.length && start + said.length <= after) {
      range.setEnd(node, start + said.length - before);
      return range;
    }
    before = after;
  }
  return null;
};

/** A field cannot mark a part of its text, so its background shows lines where the words are. */
const markField = (field: HTMLTextAreaElement, words: MarkedWords[]) => {
  const copy = document.createElement('div');
  const style = getComputedStyle(field);
  COPIED.forEach(name => { copy.style[name] = style[name]; });
  Object.assign(copy.style, {
    position: 'absolute', top: '0', left: '-10000px', visibility: 'hidden', whiteSpace: 'pre-wrap',
    boxSizing: 'border-box', width: `${field.clientWidth}px`,
  });
  const text = document.createTextNode(field.value);
  copy.append(text);
  document.body.append(copy);
  const origin = copy.getBoundingClientRect();
  const lines = words.flatMap(({ said, at, picked }) => {
    const start = placeOf(field.value, said, at);
    if (start < 0) return [];
    return [...rangeOf(text, start, start + said.length).getClientRects()].map(rect => ({
      image: picked
        ? 'linear-gradient(var(--link-offer-line), var(--link-offer-line))'
        : 'repeating-linear-gradient(90deg, var(--link-offer-line) 0 4px, transparent 4px 7px)',
      place: `${rect.left - origin.left}px ${rect.bottom - origin.top - 1}px`,
      size: `${rect.width}px 2px`,
    }));
  });
  copy.remove();
  field.style.backgroundImage = lines.map(line => line.image).join(', ');
  field.style.backgroundPosition = lines.map(line => line.place).join(', ');
  field.style.backgroundSize = lines.map(line => line.size).join(', ');
  field.style.backgroundRepeat = lines.length ? 'no-repeat' : '';
};

/** The block `uid`, wherever it is on the page. */
export const blocksOf = (uid: string) =>
  [...document.querySelectorAll<HTMLElement>(`.block-container[data-uid="${CSS.escape(uid)}"]`)];

/**
 * Marks the words in the block `uid`, wherever it is on the page, and keeps the marks right
 * while the block changes. Returns a function that takes them away.
 */
export const markWords = (uid: string, words: MarkedWords[]) => {
  const blocks = blocksOf(uid);
  // Without its children, which are blocks of their own.
  const contents = () => blocks.flatMap(block =>
    [...block.querySelectorAll<HTMLElement>('.block-content')].filter(content => content.closest('.block-container') === block));
  const fields = () => contents().flatMap(content => [...content.querySelectorAll('textarea')]);

  const draw = () => {
    fields().forEach(field => markField(field, words));
    // Without this a browser shows the marks while the block is edited, and only then.
    if (!('highlights' in CSS)) return;
    const ranges = (picked: boolean) => words.filter(word => word.picked === picked).flatMap(word =>
      contents().flatMap(content => [...content.children].filter(child => child.tagName !== 'TEXTAREA'))
        .map(shown => shownRange(shown, word))
        .filter(range => range !== null));
    CSS.highlights.set(PICKED, new Highlight(...ranges(true)));
    CSS.highlights.set(OTHER, new Highlight(...ranges(false)));
  };

  const changes = new MutationObserver(draw);
  blocks.forEach(block => changes.observe(block, { childList: true, subtree: true, characterData: true }));
  const sizes = new ResizeObserver(draw);
  blocks.forEach(block => sizes.observe(block));
  document.addEventListener('input', draw);
  draw();

  return () => {
    changes.disconnect();
    sizes.disconnect();
    document.removeEventListener('input', draw);
    fields().forEach(field => markField(field, []));
    if ('highlights' in CSS) [PICKED, OTHER].forEach(name => CSS.highlights.delete(name));
  };
};
