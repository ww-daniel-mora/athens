import { expect, Page } from '@playwright/test';
import { csrfHeaders } from '../e2e/utils';

// The made-up graph in the pictures of the website: the notes of a community garden.

/** A spring morning in the browser. The daily notes and the due dates go with it. */
export const NOW = new Date('2026-05-14T09:30:00Z');

export const maya = { displayName: 'Maya Lind', email: 'maya@garden.example', password: 'only-for-the-pictures-1' };
export const jonas = { displayName: 'Jonas Berg', email: 'jonas@garden.example', password: 'only-for-the-pictures-2' };

type Block = { text: string, uid?: string, properties?: Record<string, string>, under?: Block[] };
type Position = { title: string, relation: 'last' } | { uid: string, relation: 'last' } | { uid: string, property: string };

const b = (text: string, ...under: Block[]): Block => ({ text, under });

// The uids of the choices of Status, from athens.athens-datoms.
const status = { todo: '((5ea1d0001))', doing: '((5ea1d0002))', blocked: '((5ea1d0003))', done: '((5ea1d0004))' };

const task = (text: string, state: keyof typeof status, who: string, due: string): Block => ({
    text,
    properties: { ':entity/type': '[[Task]]', Status: status[state], Assignee: `[[@${who}]]`, Due: `[[${due}]]` },
});

const plant = (text: string, bed: string, sow: string, water: string): Block => ({
    text,
    properties: { ':entity/type': '[[Plant]]', Bed: `[[${bed}]]`, Sow: sow, Water: water },
});

const query = (type: string, settings: Record<string, string>): Block => ({
    text: '',
    properties: {
        ':entity/type': '[[athens/query]]',
        'athens/query/select': `[[${type}]]`,
        'athens/query/sort/by': ':create/time',
        'athens/query/sort/direction': 'asc',
        ...settings,
    },
});

export const COMMENTED = 'Water in the morning, never on the leaves';

const pages: Record<string, Block[]> = {
    'Spring planting': [
        // On a computer the cursor is in the first block, which then shows its text as it was typed.
        b('Plant out after the last frost, in the middle of May',
            b('**Tomatoes** wait in the [[Greenhouse]], then move to the [[South bed]]'),
            b('**Beans** go next to the corn, so that they can climb'),
            b(COMMENTED)),
        b('Before the weekend',
            task('Build a frame for the beans', 'doing', jonas.displayName, 'May 15, 2026'),
            task('Order straw for the paths', 'done', maya.displayName, 'May 12, 2026')),
        b('What we learned last year',
            b('The [[Compost]] took ^^two weeks longer^^ than we thought'),
            b('Snails love young lettuce, so the [[North bed]] gets copper tape')),
    ],
    'May 14, 2026': [
        b('Dry and sunny, 18 °C. The last frost should be behind us'),
        b('[[Spring planting]] starts this weekend',
            b('Move the tomatoes out of the [[Greenhouse]] on Saturday'),
            b('[[@Jonas Berg]] brings the frame for the beans')),
        b('Water from the [[Rain barrel]] is enough until the weekend'),
        b('Ideas for the [[Open day]]',
            b('A table with seedlings to take home'),
            b('Let children turn the [[Compost]]')),
        task('Call the school about the open day', 'todo', maya.displayName, 'May 18, 2026'),
    ],
    'May 13, 2026': [
        b('Turned the [[Compost]] and found it warm in the middle'),
        b('Idea for next year: start [[Spring planting]] with a seed swap'),
    ],
    'May 12, 2026': [
        b('Straw is here, enough for all the paths'),
        b('The [[Rain barrel]] is full again'),
    ],
    Greenhouse: [
        b('Open both windows when it is warmer than 25 °C'),
        b('Everything here moves out during [[Spring planting]]'),
    ],
    Compost: [b('Turn it every two weeks'), b('Goes on the [[South bed]] first')],
    'South bed': [b('Sun from ten in the morning'), b('Water from the [[Rain barrel]]')],
    'North bed': [b('Shade in the afternoon, good for salad')],
    'Rain barrel': [b('Holds 300 liters, about one dry week')],
    'Seed swap': [b('Every March in the [[Greenhouse]]'), b('Bring what you have too much of, such as [[Plants]] from last year')],
    'Open day': [b('Show the [[Compost]] and the [[Greenhouse]]'), b('Plan it with [[Spring planting]]')],
    Tasks: [
        task('Repair the tap at the [[Rain barrel]]', 'blocked', jonas.displayName, 'May 20, 2026'),
        task('Write the plan for the [[Open day]]', 'todo', maya.displayName, 'May 22, 2026'),
        task('Harden off the tomatoes', 'doing', maya.displayName, 'May 16, 2026'),
        task('Clean the [[Greenhouse]] windows', 'done', jonas.displayName, 'May 11, 2026'),
    ],
    'All tasks': [query('Task', { 'athens/query/layout': 'board', 'athens/query/group/by': 'Status' })],
    'Planting list': [
        plant('Tomato', 'South bed', 'March', 'Every day'),
        plant('Runner bean', 'South bed', 'May', 'Twice a week'),
        plant('Lettuce', 'North bed', 'April', 'Every day'),
        plant('Pumpkin', 'South bed', 'May', 'Twice a week'),
        plant('Chard', 'North bed', 'April', 'Once a week'),
    ],
    Plants: [query('Plant', { 'athens/query/layout': 'table' })],
};

const change = async (page: Page, ops: object[]) => {
    const response = await page.request.post('/api/v1/ops', { headers: csrfHeaders, data: { ops } });
    expect(response.ok(), await response.text()).toBe(true);
};

let made = 0;
const opsFor = (block: Block, position: Position): object[] => {
    const uid = `garden${++made}`;
    return [
        { type: 'block/new', uid, position },
        { type: 'block/save', uid, string: block.text },
        ...Object.entries(block.properties ?? {}).flatMap(([property, text]) => opsFor({ text }, { uid, property })),
        ...(block.under ?? []).flatMap(child => opsFor(child, { uid, relation: 'last' })),
    ];
};

/** Writes the garden into the empty graph of a new server. `page` is signed in. */
export const plantGarden = async (page: Page) => {
    const properties = ['Bed', 'Sow', 'Water'];
    await change(page, [
        ...[...properties, 'Plant', 'athens/query/group/by'].map(title => ({ type: 'page/new', title })),
        { type: 'block/new', uid: 'plant-type', position: { title: 'Plant', property: ':type/properties' } },
        ...properties.flatMap(name => opsFor(b(`[[${name}]]`), { uid: 'plant-type', relation: 'last' })),
    ]);
    // The browser made today's note when it opened, with an empty block.
    const today = await page.request.get(`/api/v1/blocks?near=${encodeURIComponent('May 14, 2026')}`);
    if (today.ok()) await change(page, [{ type: 'page/remove', title: 'May 14, 2026' }]);
    for (const [title, blocks] of Object.entries(pages)) {
        await change(page, [
            { type: 'page/new', title },
            ...blocks.flatMap(block => opsFor(block, { title, relation: 'last' })),
        ]);
    }

    await change(page, [
        { type: 'shortcut/remove', title: 'Welcome' },
        ...['Spring planting', 'Plants', 'All tasks'].map(title => ({ type: 'shortcut/new', title })),
    ]);
};
