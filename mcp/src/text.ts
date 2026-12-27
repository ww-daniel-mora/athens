import type { Schemas } from './athens.ts';

type Block = Schemas['FoundBlock'];

/** Lines after the first begin with a bar, which no line of a block does. */
const inside = (text: string, indent: string) => text.replaceAll('\n', `\n${indent}  | `);

const property = (name: string | undefined) => (name === undefined ? '' : `${name}:: `);

type Line = { uid: string; string: string; depth: number; property?: string | undefined; hidden?: number };

/** Blocks in reading order as a list, each with its uid: `- [uid] text`. */
export const outline = (lines: Line[]) =>
    lines.map(({ uid, string, depth, property: name, hidden = 0 }) => {
        const indent = '  '.repeat(depth);
        const more = hidden > 0 ? `\n${indent}  (${hidden} more under it)` : '';
        return `${indent}- [${uid}] ${property(name)}${inside(string, indent)}${more}`;
    }).join('\n');

/** Blocks from anywhere, each with the page and the blocks that it is under. */
export const places = (blocks: Block[]) =>
    blocks.map(({ uid, string, page, path = [], property: name }) => {
        const above = [page.title, ...path.map(({ string }) => string)].map(text => text.replaceAll('\n', ' '));
        return `- [${uid}] ${property(name)}${inside(string, '')}\n  in: ${above.join(' > ')}`;
    }).join('\n');

/** What to say when a list goes on. */
export const more = (cursor: string | null) =>
    (cursor === null ? '' : `\n\nThere is more. Ask again with everything the same and this cursor: ${cursor}`);
