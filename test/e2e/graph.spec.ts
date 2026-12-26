import { expect, Locator, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, isNarrow, pageTitleLocator, saveLastBlock, todaysDate } from './utils';
import { stamp } from './types-utils';
import { expectNoSidewaysScroll, touchPinch, touchSwipe, visit, visitPage, waitForStableLayout } from './state-utils';

// The graph is a canvas, so what it shows is read from the drawing calls of the
// last frame, and its pan and zoom from the transform d3 keeps on the canvas.

// The canvas is drawn in software here, which is slow.
test.describe.configure({ timeout: 90_000 });

type Node = { x: number, y: number, fill: string, at: { x: number, y: number } };
type Label = { text: string, font: string, centre: number };

const recordDrawing = (page: Page) => page.addInitScript(() => {
    const w = window as any;
    w.__frame = { nodes: [], labels: [], count: 0, view: '' };
    w.__hitView = '';
    const proto = CanvasRenderingContext2D.prototype as any;
    const wrap = (name: string, record: (ctx: CanvasRenderingContext2D, args: any[]) => void) => {
        const original = proto[name];
        proto[name] = function (...args: any[]) {
            // The library draws what a pointer can hit on a canvas that is not
            // in the document, a little after the visible one.
            if (this.canvas.isConnected) record(this, args);
            else if (name === 'arc') w.__hitView = this.getTransform().toString();
            return original.apply(this, args);
        };
    };
    wrap('clearRect', () => { w.__frame = { nodes: [], labels: [], count: w.__frame.count + 1, view: '' }; });
    wrap('arc', (ctx, [x, y]) => {
        w.__frame.view = ctx.getTransform().toString();
        const p = ctx.getTransform().transformPoint({ x, y });
        const box = ctx.canvas.getBoundingClientRect();
        w.__frame.nodes.push({
            x, y, fill: ctx.fillStyle,
            at: { x: box.x + p.x / devicePixelRatio, y: box.y + p.y / devicePixelRatio },
        });
    });
    wrap('fillText', (ctx, [text, x]) => {
        w.__frame.labels.push({ text, centre: x + ctx.measureText(text).width / 2, font: ctx.font });
    });
});

const nodes = (page: Page): Promise<Node[]> => page.evaluate(() => (window as any).__frame.nodes);
const boldLabels = (page: Page): Promise<Label[]> =>
    page.evaluate(() => (window as any).__frame.labels.filter((l: Label) => l.font.startsWith('bold')));
const transform = (canvas: Locator): Promise<{ k: number, x: number, y: number }> =>
    canvas.evaluate((el: any) => ({ k: el.__zoom.k, x: el.__zoom.x, y: el.__zoom.y }));

// The layout stops after a while, and the canvas is then drawn only on demand.
// A tap is read from the hit map, so wait for that to show the same view. The quiet
// frames count from here: a zoom just before this may not be drawn yet.
const waitForGraphAtRest = async (page: Page) => {
    await page.evaluate(() => { delete (window as any).__rest; });
    await page.waitForFunction(() => {
        const w = window as any;
        const rest = w.__rest?.count === w.__frame.count ? w.__rest.frames + 1 : 0;
        w.__rest = { count: w.__frame.count, frames: rest };
        return w.__frame.nodes.length > 0 && rest >= 30 && w.__hitView === w.__frame.view;
    }, undefined, { polling: 'raf', timeout: 30_000 });
};

const openGraph = async (page: Page) => {
    await recordDrawing(page);
    await bootWithFeatures(page, {});
    await createPage(page, `graph ${stamp()}`);
    await createPage(page, `graph ${stamp()} too`);
    await visit(page, '/graph');
    await waitForStableLayout(page);
    const canvas = page.locator('main canvas');
    await expect(canvas).toBeVisible();
    return canvas;
};

// The nodes a pointer can reach: the toolbar lies over the top of the canvas,
// and from md up the controls over a corner.
const reachableNodes = async (page: Page): Promise<Node[]> => {
    const all = await nodes(page);
    const reachable = await page.evaluate(points => points.map(({ x, y }) =>
        document.elementFromPoint(x, y)?.tagName === 'CANVAS'), all.map(n => n.at));
    return all.filter((_, i) => reachable[i]);
};

// A point of the canvas a pointer can reach, a finger clear of every node.
const emptyPoint = async (page: Page, canvas: Locator) => {
    const box = (await canvas.boundingBox())!;
    const point = await page.evaluate(([left, top, width, height]) => {
        const nodes: Node[] = (window as any).__frame.nodes;
        for (let y = top + height - 20; y > top; y -= 20) {
            for (let x = left + 20; x < left + width - 100; x += 20) {
                if (document.elementFromPoint(x, y)?.tagName === 'CANVAS'
                    && nodes.every(n => Math.hypot(n.at.x - x, n.at.y - y) > 60)) return { x, y };
            }
        }
        return null;
    }, [box.x, box.y, box.width, box.height]);
    expect(point, 'room beside the nodes').not.toBeNull();
    return point!;
};

// The canvas is as large as the space the page leaves it, which the graph
// controls share below md.
const expectCanvasFillsPage = async (page: Page, canvas: Locator) => {
    await expect.poll(() => canvas.evaluate((el: HTMLCanvasElement) => {
        const main = el.closest('main')!;
        const style = getComputedStyle(main);
        const controls = document.querySelector('[data-testid="graph-controls"]') as HTMLElement;
        const below = getComputedStyle(controls).position === 'static' ? controls.offsetHeight : 0;
        const box = el.getBoundingClientRect();
        return [
            Math.round(box.width - (main.clientWidth - parseFloat(style.paddingLeft) - parseFloat(style.paddingRight))),
            Math.round(box.height + below - (main.clientHeight - parseFloat(style.paddingTop) - parseFloat(style.paddingBottom))),
        ].map(difference => Math.abs(difference) <= 1 ? 0 : difference);
    })).toEqual([0, 0]);
    await expectNoSidewaysScroll(page);
};

test('the graph follows the size of its page and keeps its layout', async ({ page }) => {
    const canvas = await openGraph(page);
    await expectCanvasFillsPage(page, canvas);
    await waitForGraphAtRest(page);
    const layout = async () => (await nodes(page)).map(n => `${n.x},${n.y}`);
    const before = await layout();

    const { width, height } = page.viewportSize()!;
    for (const size of [{ width: height, height: width }, { width: width - 60, height: height - 200 }, { width, height }]) {
        await page.setViewportSize(size);
        await expectCanvasFillsPage(page, canvas);
        // Two frames on, a layout that had restarted would be far from where it
        // was.
        await page.evaluate(() => new Promise(done => requestAnimationFrame(() => requestAnimationFrame(done))));
        expect(await layout()).toEqual(before);
    }
});

test('the graph controls leave the canvas free on a phone and take a finger', async ({ page, hasTouch }) => {
    const canvas = await openGraph(page);
    const controls = page.getByTestId('graph-controls');
    for (const section of ['Nodes', 'Forces']) await controls.getByRole('button', { name: section }).click();
    await expect(controls.getByRole('spinbutton')).toHaveCount(3);
    await waitForStableLayout(page);

    if (isNarrow(page)) {
        const above = (await canvas.boundingBox())!;
        const below = (await controls.boundingBox())!;
        expect(above.y + above.height).toBeLessThanOrEqual(below.y + 0.5);
        expect(above.height).toBeGreaterThanOrEqual(page.viewportSize()!.height / 3);
        await expectCanvasFillsPage(page, canvas);
    }
    if (hasTouch) {
        const targets = controls.locator('button, input[type="number"], label:has(input[type="checkbox"])');
        expect(await targets.count()).toBe(7);
        for (const target of await targets.all()) {
            expect((await target.boundingBox())!.height, await target.innerText()).toBeGreaterThanOrEqual(44);
        }
    }
});

test('a drag pans the graph and a pinch zooms it, not the page', async ({ page, browserName, hasTouch }) => {
    const canvas = await openGraph(page);
    await waitForGraphAtRest(page);
    const box = (await canvas.boundingBox())!;
    const middle = { x: box.x + box.width / 2, y: box.y + box.height / 2 };
    const inView = (n: Node) => n.at.x < box.x + box.width - 100 && n.at.y < box.y + box.height - 100;
    const node = (await reachableNodes(page)).find(inView)!;
    const to = { x: node.at.x + 80, y: node.at.y + 60 };

    const start = await transform(canvas);
    if (hasTouch && browserName === 'chromium') {
        // From on top of a node: a finger pans there too.
        await touchSwipe(page, node.at, to);
        await expect.poll(async () => (await transform(canvas)).x - start.x).toBeGreaterThan(40);
        const panned = await transform(canvas);
        expect(panned.y - start.y).toBeGreaterThan(30);
        expect(panned.k).toBe(start.k);
        expect((await nodes(page)).some(n => n.x === node.x && n.y === node.y), 'the node stayed put').toBe(true);

        await touchPinch(page, middle, 80, 240);
        await expect.poll(async () => (await transform(canvas)).k / panned.k).toBeGreaterThan(2);
        const zoomed = await transform(canvas);
        await touchPinch(page, middle, 240, 120);
        await expect.poll(async () => (await transform(canvas)).k / zoomed.k).toBeLessThan(0.7);
        expect(await page.evaluate(() => window.visualViewport!.scale)).toBe(1);
    } else {
        // Playwright can move only a mouse here. Start on the empty canvas.
        const empty = await emptyPoint(page, canvas);
        await page.mouse.move(empty.x, empty.y);
        await page.mouse.down();
        await page.mouse.move(empty.x + 80, empty.y - 60, { steps: 10 });
        await page.mouse.up();
        await expect.poll(async () => (await transform(canvas)).x - start.x).toBeGreaterThan(40);
    }
});

// Turns the wheel about `at` until the zoom passes `to`. How far one turn zooms
// depends on the screen's density.
const zoomTo = async (page: Page, canvas: Locator, at: { x: number, y: number }, to: number) => {
    const direction = Math.sign((await transform(canvas)).k - to);
    await page.mouse.move(at.x, at.y);
    await expect.poll(async () => {
        await page.mouse.wheel(0, direction * 200);
        return Math.sign((await transform(canvas)).k - to);
    }, { intervals: [100] }).not.toBe(direction);
    await waitForGraphAtRest(page);
};

// The node with the most room around it, zoomed in on so that no other node
// takes its tap. The wheel zooms about the pointer, so the node stays put.
const loneNode = async (page: Page, canvas: Locator): Promise<Node> => {
    const box = (await canvas.boundingBox())!;
    const all = await nodes(page);
    const room = (n: Node) => Math.min(...all.filter(o => o !== n)
        .map(o => Math.hypot(o.at.x - n.at.x, o.at.y - n.at.y)));
    const node = (await reachableNodes(page))
        .filter(n => n.at.x > box.x + 40 && n.at.x < box.x + box.width - 40 && n.at.y < box.y + box.height - 40)
        .sort((a, b) => room(b) - room(a))[0];
    await zoomTo(page, canvas, node.at, 6);
    return (await nodes(page)).find(n => n.x === node.x && n.y === node.y)!;
};

// Zoomed far out, a node is a dot a few pixels wide. The tap lands to the left
// of one, on the canvas, where no other node is nearer. Nor on the edge of what
// picks up another one, 22px from it: a pixel that two share picks up neither.
test('a finger picks up a node from beside it', async ({ page, hasTouch }) => {
    const canvas = await openGraph(page);
    await waitForGraphAtRest(page);
    const box = (await canvas.boundingBox())!;
    await zoomTo(page, canvas, { x: box.x + box.width / 2, y: box.y + box.height / 2 }, 0.5);
    const beside = await page.evaluate(() => {
        const all: Node[] = (window as any).__frame.nodes;
        return all.map(n => ({ x: n.at.x - 16, y: n.at.y })).find(({ x, y }) =>
            document.elementFromPoint(x, y)?.tagName === 'CANVAS'
            && all.map(n => Math.hypot(n.at.x - x, n.at.y - y)).every(d => d > 15 && Math.abs(d - 22) > 2));
    });
    expect(beside, 'a node with room to its left').toBeDefined();

    if (!hasTouch) {
        // A mouse is exact: this far off it clicks the empty canvas.
        await page.mouse.click(beside!.x, beside!.y);
        await expect(page).toHaveURL(/#\/graph/);
        return;
    }
    await page.touchscreen.tap(beside!.x, beside!.y);
    await expect.poll(async () => (await boldLabels(page)).length).toBeGreaterThan(0);
    await expect(page).toHaveURL(/#\/graph/);
});

test('a tap selects a node and a second tap opens it, a click opens it at once', async ({ page, hasTouch }) => {
    const canvas = await openGraph(page);
    await waitForGraphAtRest(page);
    const node = await loneNode(page, canvas);
    // Neighbours of the selected node are bold too; its own title is the one
    // centred on it.
    const selected = async () => (await boldLabels(page)).filter(l => Math.abs(l.centre - node.x) < 0.01);

    if (!hasTouch) {
        await page.mouse.click(node.at.x, node.at.y);
        await expect(page).toHaveURL(/#\/page(-t)?\//);
        return;
    }
    await page.touchscreen.tap(node.at.x, node.at.y);
    await expect.poll(async () => (await selected()).length).toBe(1);
    await expect(page).toHaveURL(/#\/graph/);
    const [{ text: title }] = await selected();

    // A tap on the empty canvas lets go of it.
    const empty = await emptyPoint(page, canvas);
    await page.touchscreen.tap(empty.x, empty.y);
    await expect.poll(() => boldLabels(page)).toEqual([]);

    await waitForGraphAtRest(page);
    await page.touchscreen.tap(node.at.x, node.at.y);
    await expect.poll(async () => (await selected()).map(l => l.text)).toEqual([title]);
    await page.touchscreen.tap(node.at.x, node.at.y);
    await expect(page.locator(pageTitleLocator).first()).toHaveText(title);
});

test('a page shows its local graph in the right sidebar', async ({ page }) => {
    await recordDrawing(page);
    await bootWithFeatures(page, {});
    const title = `local graph ${stamp()}`;
    await createPage(page, `${title} source`);
    await saveLastBlock(page, `see [[${title}]]`);
    await visitPage(page, title);
    await page.getByRole('button', { name: 'Page menu' }).first().click();
    await page.getByRole('menuitem', { name: 'Show Local Graph' }).click();

    const sidebar = page.locator('#right-sidebar');
    const canvas = sidebar.locator('canvas');
    await expect(canvas).toBeVisible();
    const card = sidebar.locator('.graph-page').filter({ has: page.locator('canvas') }).last();
    await expect.poll(async () => {
        const [inner, outer] = [await canvas.boundingBox(), await card.boundingBox()];
        return [inner!.width - outer!.width, inner!.height - outer!.height].map(d => Math.abs(Math.round(d)));
    }).toEqual([0, 0]);
    // The page, and the page that links to it, which nothing links to.
    await expect.poll(async () => (await nodes(page)).length).toBe(2);

    await sidebar.getByRole('button', { name: 'Local options' }).click();
    const depth = sidebar.getByLabel('Local depth');
    await depth.fill('');
    await expect.poll(async () => (await nodes(page)).length).toBe(2);
    await depth.blur();
    await expect(depth).toHaveValue('1');
});

test('the local graph of a daily note shows it, also when the graph leaves daily notes out', async ({ page }) => {
    await openGraph(page);
    const controls = page.getByTestId('graph-controls');
    await controls.getByRole('button', { name: 'Nodes' }).click();
    for (const name of ['Daily notes', 'Orphan nodes']) await controls.getByText(name, { exact: true }).click();
    await visitPage(page, todaysDate());
    await page.getByRole('button', { name: 'Page menu' }).first().click();
    await page.getByRole('menuitem', { name: 'Show Local Graph' }).click();
    await expect(page.locator('#right-sidebar canvas')).toBeVisible();
    await expect.poll(async () => (await nodes(page)).length).toBeGreaterThan(0);
});

const openControls = async (page: Page) => {
    const controls = page.getByTestId('graph-controls');
    for (const section of ['Nodes', 'Forces']) await controls.getByRole('button', { name: section }).click();
    return controls;
};

test('the graph follows its forces', async ({ page }) => {
    await openGraph(page);
    const spread = () => nodes(page).then(all => Math.max(...all.map(n => n.x)) - Math.min(...all.map(n => n.x)));
    const controls = await openControls(page);
    await waitForGraphAtRest(page);
    const before = await spread();
    await controls.getByLabel('Attraction force').fill('-30');
    await expect.poll(spread, 'pages push each other further apart').toBeGreaterThan(before * 1.1);
});

test('the graph keeps a number that fits and refuses one that does not', async ({ page }) => {
    await openGraph(page);
    const controls = await openControls(page);
    const attraction = controls.getByLabel('Attraction force');
    await attraction.fill('-30');
    const levels = controls.getByLabel('Highlighted link levels');
    await levels.fill('3');
    await levels.fill('9');
    await levels.blur();
    await expect(levels).toHaveValue('3');
    await controls.getByLabel('Link distance').fill('70');

    await page.reload();
    await openControls(page);
    await expect(levels).toHaveValue('3');
    await expect(attraction).toHaveValue('-30');
    await expect(controls.getByLabel('Link distance')).toHaveValue('70');
});
