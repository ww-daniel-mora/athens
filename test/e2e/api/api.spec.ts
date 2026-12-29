// A client that knows nothing of Athens but docs/openapi.json: its types are made from
// that by `yarn api:reference`.
import createClient from 'openapi-fetch';
import { expect, test } from '@playwright/test';
import type { components, paths } from '../../../docs/openapi';
import { exactBlock, waitForBoot } from '../utils';

type Page = components['schemas']['Page'];

const connect = (baseUrl: string, headers: Record<string, string> = {}) => createClient<paths>({ baseUrl, headers });

const fromBrowser = { 'X-Requested-With': 'XMLHttpRequest' };

const unique = (name: string) => `${name} ${Date.now().toString(36)}${Math.random().toString(36).slice(2, 6)}`;

// An admin, with the session of the browser.
const admin = async (page: import('@playwright/test').Page, baseURL: string) => {
    await waitForBoot(page);
    const cookie = (await page.context().cookies()).map(c => `${c.name}=${c.value}`).join('; ');
    return connect(baseURL, { ...fromBrowser, cookie });
};

// A program with a token of that admin.
const program = async (page: import('@playwright/test').Page, baseURL: string) => {
    const { data: token } = await (await admin(page, baseURL)).POST('/api/v1/tokens', { body: { displayName: 'api.spec', access: 'write' } });
    return connect(baseURL, { Authorization: `Bearer ${token!.value}` });
};

test('a program can write and read a graph', async ({ page, baseURL }) => {
    const api = await program(page, baseURL!);
    const title = unique('From a program');
    const uid = unique('block').replace(' ', '-');

    const change = {
        id: crypto.randomUUID(),
        ops: [
            { type: 'page/new' as const, title },
            { type: 'block/new' as const, uid, position: { title, relation: 'first' as const } },
            { type: 'block/save' as const, uid, string: 'Hello' },
        ],
    };
    const first = await api.POST('/api/v1/ops', { body: change });
    const again = await api.POST('/api/v1/ops', { body: change });
    expect(first.data!.seq).toBeGreaterThan(0);
    expect(again.data).toEqual(first.data);

    const { data: read } = await api.GET('/api/v1/blocks', { params: { query: { near: title } } });
    expect(read!.data.map(block => block.string)).toEqual(['Hello']);

    // Whoever has the graph open sees it.
    await page.goto(`/#/page-t/${encodeURIComponent(title)}`);
    await expect(exactBlock(page, 'Hello')).toBeVisible();

    const { data: history } = await api.GET('/api/v1/pages/{title}/history', { params: { path: { title } } });
    expect(history!.data.map(({ seq }) => seq)).toEqual([first.data!.seq]);
    expect(Date.parse(history!.data[0].time!)).toBeGreaterThan(Date.now() - 600_000);
});

test('a list is read to its end, whatever it is a list of', async ({ page, baseURL }) => {
    const api = await program(page, baseURL!);
    const prefix = unique('Listed');
    const titles = [1, 2, 3, 4, 5].map(n => `${prefix} ${n}`);
    await api.POST('/api/v1/ops', { body: { ops: titles.map(title => ({ type: 'page/new' as const, title })) } });

    // The one form of a list is why this can be written once.
    async function* all<T>(ask: (cursor?: string) => Promise<{ data?: { data: T[]; meta: { nextCursor: string | null } } }>) {
        for (let cursor: string | undefined; ;) {
            const { data: list } = await ask(cursor);
            yield* list!.data;
            if (!list!.meta.nextCursor) return;
            cursor = list!.meta.nextCursor;
        }
    }

    const pages: Page[] = await Array.fromAsync(all(cursor => api.GET('/api/v1/pages', { params: { query: { limit: 2, cursor } } })));
    expect(pages.map(({ title }) => title).filter(title => title.startsWith(prefix))).toEqual(titles);
    expect(new Set(pages.map(({ uid }) => uid)).size).toBe(pages.length);

    const users = await Array.fromAsync(all(cursor => api.GET('/api/v1/users', { params: { query: { limit: 1, cursor } } })));
    expect(users.map(({ displayName }) => displayName)).toContain('E2E Test');
});

test('someone is invited, works with a token, and is sent away', async ({ page, baseURL }) => {
    const api = await admin(page, baseURL!);
    const visitor = connect(baseURL!, fromBrowser);

    const { data: invite } = await api.POST('/api/v1/admin/invites', { body: { kind: 'link', role: 'member', graph: 'first' } });
    const inviteToken = decodeURIComponent(invite!.url!.split('/').pop()!);
    const { data: invites } = await api.GET('/api/v1/admin/invites', {});
    expect(invites!.data.map(({ uid }) => uid)).toContain(invite!.uid);
    expect(JSON.stringify(invites)).not.toContain(inviteToken);

    const person = { inviteToken, email: `${unique('ann').replace(' ', '-')}@athens.test`, displayName: 'Ann', password: 'a password that is only for tests' };
    const joined = await visitor.POST('/api/v1/auth/complete-invite', { body: person });
    expect(joined.response.status).toBe(201);
    const uid = joined.data!.uid;
    const reused = await visitor.POST('/api/v1/auth/complete-invite', { body: { ...person, email: `x${person.email}` } });
    expect(reused.error!.status).toBe(409);

    const cookie = joined.response.headers.getSetCookie().map(c => c.split(';')[0]).join('; ');
    const { data: token } = await connect(baseURL!, { ...fromBrowser, cookie }).POST('/api/v1/tokens', { body: { access: 'read' } });
    const ann = connect(baseURL!, { Authorization: `Bearer ${token!.value}` });
    expect((await ann.GET('/api/v1/whoami', {})).data).toMatchObject({ uid, role: 'member' });
    expect((await ann.POST('/api/v1/ops', { body: { ops: [{ type: 'page/new', title: unique('Not allowed') }] } })).error).toMatchObject({ status: 403 });

    const annHerself = connect(baseURL!, { ...fromBrowser, cookie });
    expect((await annHerself.GET('/api/v1/admin/users', {})).error).toMatchObject({ status: 403, type: 'urn:athens:problem:admin-required' });
    await api.PATCH('/api/v1/users/{uid}', { params: { path: { uid } }, body: { role: 'admin' } });
    expect((await annHerself.GET('/api/v1/admin/users', {})).response.status).toBe(200);
    // Whatever the account may do, a token has nothing to do with accounts.
    expect((await ann.GET('/api/v1/admin/users', {})).response.status).toBe(403);

    expect((await api.DELETE('/api/v1/users/{uid}', { params: { path: { uid } } })).response.status).toBe(204);
    expect((await ann.GET('/api/v1/whoami', {})).response.status).toBe(401);
});
