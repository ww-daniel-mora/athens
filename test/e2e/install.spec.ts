import * as http from 'http';
import { expect, Page } from '@playwright/test';
import { test } from './web-test';
import { bootWithFeatures, createPage, menuButtonLocator, saveLastBlock, waitForRemoteIdle } from './utils';

// What a browser needs to put Athens on a home screen.

type Icon = { src: string, sizes: string, type: string, purpose?: string };

const sizeOf = (page: Page, url: string) => page.evaluate(async (url) => {
    const image = await createImageBitmap(await (await fetch(url)).blob());
    return `${image.width}x${image.height}`;
}, url);

test('the server offers a manifest with icons of the sizes it names', async ({ page }) => {
    await page.goto('/');
    const link = page.locator('link[rel="manifest"]');
    await expect(link).toHaveAttribute('crossorigin', 'use-credentials');
    const url = await link.evaluate((el: HTMLLinkElement) => el.href);

    const response = await page.request.get(url);
    expect(response.headers()['content-type']).toBe('application/manifest+json');
    const manifest = await response.json();
    expect(manifest).toMatchObject({ name: 'Athens', display: 'standalone', start_url: './' });

    const icons: Icon[] = manifest.icons;
    expect(icons.map(i => `${i.sizes} ${i.purpose ?? 'any'}`).sort())
        .toEqual(['192x192 any', '512x512 any', '512x512 maskable']);
    for (const icon of icons) {
        expect(await sizeOf(page, new URL(icon.src, url).href), icon.src).toBe(icon.sizes);
    }
});

// Android cuts a maskable icon down to as little as a circle of 80% of its
// width, so everything drawn must lie inside that circle.
test('the maskable icon keeps the logo inside the safe zone', async ({ page }) => {
    await page.goto('/');
    const { drawn, outside, transparent } = await page.evaluate(async () => {
        const image = await createImageBitmap(await (await fetch('/icons/icon-maskable-512.png')).blob());
        const context = new OffscreenCanvas(image.width, image.height).getContext('2d')!;
        context.drawImage(image, 0, 0);
        const { data } = context.getImageData(0, 0, image.width, image.height);
        const counts = { drawn: 0, outside: 0, transparent: 0 };
        for (let i = 0; i < data.length; i += 4) {
            const x = (i / 4) % image.width - image.width / 2;
            const y = Math.floor(i / 4 / image.width) - image.height / 2;
            if (data[i + 3] < 255) counts.transparent++;
            if (data[i] > 200) continue;
            counts.drawn++;
            if (Math.hypot(x, y) > image.width * 0.4) counts.outside++;
        }
        return counts;
    });
    expect(drawn).toBeGreaterThan(5000);
    expect(outside).toBe(0);
    expect(transparent).toBe(0);
});

// A proxy that lets nothing through without its own cookie, as a login page in
// front of the server does. `refusal` is what it answers then. While `away` is a
// status it has lost the server, and while it is 'gone' nothing answers at all, as
// without a connection. (Playwright's own offline mode does not reach a service
// worker in Firefox.) It serves Athens under `path`.
const loginProxy = async (target: string, path = '/') => {
    const proxy = {
        url: '',
        away: undefined as number | 'gone' | undefined,
        refusal: 401,
        close: () => { server.closeAllConnections(); server.close(); },
    };
    const server = http.createServer((request, response) => {
        if (proxy.away === 'gone') {
            request.socket.destroy();
            return;
        }
        if (request.url === '/login') {
            response.writeHead(200, { 'Content-Type': 'text/html' }).end('<h1>Log in to the proxy</h1>');
            return;
        }
        if (proxy.away) {
            response.writeHead(proxy.away).end('Away');
            return;
        }
        if (!request.headers.cookie?.includes('proxy-session=ok')) {
            response.writeHead(proxy.refusal, proxy.refusal === 302 ? { Location: '/login' } : {}).end('Refused');
            return;
        }
        const url = new URL(request.url!.replace(path, '/'), target);
        request.pipe(http.request(url, { method: request.method, headers: request.headers },
            answer => {
                response.writeHead(answer.statusCode!, answer.headers);
                answer.pipe(response);
            }));
    });
    await new Promise<void>(resolve => server.listen(0, 'localhost', resolve));
    const { port } = server.address() as { port: number };
    proxy.url = `http://localhost:${port}${path}`;
    return proxy;
};

test('Chrome finds it installable, behind a login proxy too', async ({ page, context, baseURL, browserName }) => {
    test.skip(browserName !== 'chromium', 'only Chromium tells what it thinks of a manifest');
    const proxy = await loginProxy(baseURL!);
    try {
        await context.addCookies([{ name: 'proxy-session', value: 'ok', url: proxy.url }]);
        await page.goto(proxy.url);
        const cdp = await context.newCDPSession(page);
        const manifest = await cdp.send('Page.getAppManifest');
        expect(manifest.errors).toEqual([]);
        expect(manifest.data).toContain('"Athens"');
        const { installabilityErrors } = await cdp.send('Page.getInstallabilityErrors');
        // Playwright's context is private, as an incognito window is, and
        // nothing can be installed from one.
        expect(installabilityErrors.map(e => e.errorId).filter(id => id !== 'in-incognito')).toEqual([]);
    } finally {
        proxy.close();
    }
});

// Resolves when the worker is ready for the next load of the page.
const workerIsReady = (page: Page) => page.evaluate(async () => { await navigator.serviceWorker.ready; });

const unreachable = (page: Page) => page.getByRole('heading', { name: 'Athens cannot reach its server' });

// The page at a proxy, with the worker in place.
const openThrough = async (page: Page, proxy: { url: string }) => {
    await page.context().addCookies([{ name: 'proxy-session', value: 'ok', url: proxy.url }]);
    await page.goto(proxy.url);
    await workerIsReady(page);
};

test('without a connection a page says so, and Athens opens when there is one', async ({ page, baseURL }) => {
    const proxy = await loginProxy(baseURL!);
    try {
        await openThrough(page, proxy);
        proxy.away = 'gone';
        await page.goto(proxy.url);
        await expect(unreachable(page)).toBeVisible();
        await page.getByRole('button', { name: 'Try again' }).click();
        await expect(unreachable(page)).toBeVisible();

        proxy.away = undefined;
        await expect(page.locator('#app')).toBeAttached({ timeout: 15_000 });
        await expect(unreachable(page)).toHaveCount(0);
    } finally {
        proxy.close();
    }
});

test('the page for a lost server has the theme that was chosen in Athens', async ({ page, baseURL }) => {
    const proxy = await loginProxy(baseURL!);
    try {
        await openThrough(page, proxy);
        const bar = page.locator('meta[name="theme-color"]');
        const inAthens: (string | null)[] = [];
        for (const theme of ['light', 'dark']) {
            if (theme === 'dark') {
                await page.evaluate(() => {
                    const w: any = window;
                    w.re_frame.core.dispatch(w.cljs.core.vector(w.cljs.core.keyword('theme', 'toggle')));
                });
            }
            await expect(page.locator('body')).toHaveClass(new RegExp(`is-theme-${theme}`));
            await expect(bar).not.toHaveAttribute('content', inAthens[0] ?? '');
            const color = await bar.getAttribute('content');
            inAthens.push(color);
            proxy.away = 'gone';
            await page.goto(proxy.url);
            await expect(unreachable(page)).toBeVisible();
            expect(await bar.getAttribute('content')).toBe(color);
            const floor = await page.evaluate(() => getComputedStyle(document.body).backgroundColor);
            const hex = floor.match(/\d+/g)!.map(n => Number(n).toString(16).padStart(2, '0')).join('');
            expect(`#${hex}`.toUpperCase()).toBe(color!.toUpperCase());
            proxy.away = undefined;
            await expect(page.locator('body')).toHaveClass(/is-theme-/, { timeout: 30_000 });
        }
    } finally {
        proxy.close();
    }
});

for (const path of ['/', '/athens/']) {
    test(`a proxy that lost the server gives the same page at ${path}`, async ({ page, baseURL }) => {
        const proxy = await loginProxy(baseURL!, path);
        try {
            await openThrough(page, proxy);
            for (const status of [502, 503, 504]) {
                proxy.away = status;
                await page.goto(proxy.url);
                await expect(unreachable(page), `${status}`).toBeVisible();
                // Only the address that opens Athens.
                const other = await page.goto(`${proxy.url}health-check`);
                expect(await other!.text()).toBe('Away');
            }
            proxy.away = undefined;
            await page.goto(proxy.url);
            await expect(page.locator('#app')).toBeAttached();
        } finally {
            proxy.close();
        }
    });
}

for (const [refusal, shown] of [[302, 'Log in to the proxy'], [401, 'Refused']] as const) {
    test(`a login that ran out shows the proxy's own answer, ${refusal}`, async ({ page, context, baseURL }) => {
        const proxy = await loginProxy(baseURL!);
        proxy.refusal = refusal;
        try {
            await openThrough(page, proxy);
            await context.clearCookies({ name: 'proxy-session' });
            await page.goto(proxy.url);
            await expect(page.getByText(shown)).toBeVisible();

            // The same when it ran out while the server was away.
            proxy.away = 502;
            await page.goto(proxy.url);
            await expect(unreachable(page)).toBeVisible();
            proxy.away = undefined;
            await expect(page.getByText(shown)).toBeVisible({ timeout: 15_000 });
        } finally {
            proxy.close();
        }
    });
}

test('the worker keeps nothing of the graph on the device', async ({ page }) => {
    await bootWithFeatures(page);
    await workerIsReady(page);
    await page.reload();
    await createPage(page, `worker ${Date.now().toString(36)}`);
    await saveLastBlock(page, 'only on the server');
    await waitForRemoteIdle(page);
    expect(await page.evaluate(() => navigator.serviceWorker.controller?.scriptURL)).toContain('/service-worker.js');
    expect(await page.evaluate(() => caches.keys())).toEqual([]);
});

test('settings has a button to install Athens while the browser offers it', async ({ page }) => {
    await bootWithFeatures(page);
    const settings = page.getByRole('button', { name: 'Settings', exact: true });
    if (!await settings.isVisible()) await page.locator(menuButtonLocator).first().click();
    await settings.click();
    const install = page.getByRole('dialog').getByRole('button', { name: 'Install', exact: true });
    await expect(page.getByRole('dialog').getByText('Browser preferences', { exact: true })).toBeVisible();
    await expect(install).toHaveCount(0);

    await page.evaluate(() => {
        const event = Object.assign(new Event('beforeinstallprompt', { cancelable: true }),
            { prompt: () => { (window as any).asked = true; } });
        window.dispatchEvent(event);
    });
    await install.click();
    expect(await page.evaluate(() => (window as any).asked)).toBe(true);
    await expect(install).toHaveCount(0);
});
