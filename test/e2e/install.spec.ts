import * as http from 'http';
import { expect, Page } from '@playwright/test';
import { test } from './web-test';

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
    const touchIcon = await page.locator('link[rel="apple-touch-icon"]').evaluate((el: HTMLLinkElement) => el.href);
    expect(await sizeOf(page, touchIcon)).toBe('180x180');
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
// front of the server does.
const loginProxy = async (target: string) => {
    const server = http.createServer((request, response) => {
        if (!request.headers.cookie?.includes('proxy-session=ok')) {
            response.writeHead(401).end();
            return;
        }
        request.pipe(http.request(new URL(request.url!, target), { method: request.method, headers: request.headers },
            answer => {
                response.writeHead(answer.statusCode!, answer.headers);
                answer.pipe(response);
            }));
    });
    await new Promise<void>(resolve => server.listen(0, 'localhost', resolve));
    const { port } = server.address() as { port: number };
    return { url: `http://localhost:${port}/`, close: () => { server.closeAllConnections(); server.close(); } };
};

test('Chrome finds it installable, behind a login proxy too', async ({ page, context, baseURL, browserName }) => {
    // Only Chromium tells what it thinks of a manifest.
    const proxy = await loginProxy(baseURL!);
    try {
        await context.addCookies([{ name: 'proxy-session', value: 'ok', url: proxy.url }]);
        await page.goto(proxy.url);
        if (browserName !== 'chromium') return;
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
