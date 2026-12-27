import type { Schemas } from './athens.ts';

type Block = Schemas['FoundBlock'];

/** Lines after the first stand under the text, so they do not look like blocks. */
const inside = (text: string, indent: string) => text.replaceAll('\n', `\n${indent}  `);

const property = (name: string | undefined) => (name === undefined ? '' : `${name}:: `);

/** Blocks in reading order as a list, each with its uid: `- [uid] text`. */
export const outline = (blocks: Block[]) => {
    const opened = new Set(blocks.map(({ parent }) => parent));
    return blocks.map(({ uid, string, depth = 0, childCount, property: name }) => {
        const indent = '  '.repeat(depth);
        const hidden = childCount > 0 && !opened.has(uid) ? ` (${childCount} more under it)` : '';
        return `${indent}- [${uid}] ${property(name)}${inside(string, indent)}${hidden}`;
    }).join('\n');
};

/** Blocks from anywhere, each with the page and the blocks that it is under. */
export const places = (blocks: Block[]) =>
    blocks.map(({ uid, string, page, path = [], property: name }) => {
        const above = [page.title, ...path.map(({ string }) => string)].map(text => text.replaceAll('\n', ' '));
        return `- [${uid}] ${property(name)}${inside(string, '')}\n  in: ${above.join(' > ')}`;
    }).join('\n');

/** What to say when a list goes on. */
export const more = (cursor: string | null) =>
    (cursor === null ? '' : `\n\nThere is more. Ask again with everything the same and this cursor: ${cursor}`);
