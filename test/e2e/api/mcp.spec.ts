// The MCP server in `mcp/`, as an agent has it: its own process, reached with the official
// client, next to an Athens with nothing in front of it.
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';
import { createInterface } from 'node:readline';
import { Client, StreamableHTTPClientTransport } from '@modelcontextprotocol/client';
import { expect, test as base } from '@playwright/test';
import { exactBlock, waitForBoot } from '../utils';

const unique = (name: string) => `${name} ${Date.now().toString(36)}${Math.random().toString(36).slice(2, 6)}`;

type Agent = {
    names: string[];
    use: (tool: string, args: Record<string, unknown>) => Promise<string>;
    refused: (tool: string, args: Record<string, unknown>) => Promise<string>;
};

type Fixtures = {
    /** The Athens that the MCP server uses. */
    athensUrl: string;
    /** More of its environment. */
    settings: Record<string, string>;
    mcpUrl: URL;
    /** An agent whose token, of the person in the browser, has this access. */
    agent: (access: 'read' | 'write', options?: ConstructorParameters<typeof Client>[1]) => Promise<Agent>;
};

const test = base.extend<Fixtures>({
    athensUrl: ({ baseURL }, use) => use(baseURL!),

    settings: [{}, { option: true }],

    mcpUrl: async ({ athensUrl, settings }, use) => {
        const server = spawn(process.execPath, ['mcp/src/main.ts'], {
            env: { ...process.env, ATHENS_URL: athensUrl, PORT: '0', ...settings },
            stdio: ['ignore', 'pipe', 'inherit'],
        });
        const [line] = await once(createInterface(server.stdout), 'line');
        await use(new URL(`http://localhost:${/port (\d+)/.exec(line)![1]}/mcp`));
        server.kill();
        await once(server, 'exit');
    },

    agent: async ({ page, mcpUrl }, use) => {
        await waitForBoot(page);
        const clients: Client[] = [];
        await use(async (access, options) => {
            const made = await page.request.post('/api/v1/tokens', {
                data: { displayName: 'mcp.spec', access },
                headers: { 'X-Requested-With': 'XMLHttpRequest' },
            });
            const { value } = await made.json();
            const client = new Client({ name: 'mcp.spec', version: '1' }, options);
            clients.push(client);
            await client.connect(new StreamableHTTPClientTransport(mcpUrl, { requestInit: { headers: { Authorization: `Bearer ${value}` } } }));
            const call = async (isError: boolean, name: string, args: Record<string, unknown>) => {
                const result = await client.callTool({ name, arguments: args });
                const text = result.content.map(part => (part.type === 'text' ? part.text : '')).join('');
                expect(result.isError ?? false, text).toBe(isError);
                return text;
            };
            return {
                names: (await client.listTools()).tools.map(({ name }) => name).sort(),
                use: (name, args) => call(false, name, args),
                refused: (name, args) => call(true, name, args),
            };
        });
        await Promise.all(clients.map(client => client.close()));
    },
});

const reading = ['find', 'look_around', 'page_history', 'read', 'what_links_here'];
const uidOf = (outline: string, text: string) => new RegExp(`\\[([^\\]]+)\\] ${text}`).exec(outline)![1];

test('an agent reads and writes a graph', async ({ page, agent }) => {
    const { names, use, refused } = await agent('write');
    expect(names).toEqual([...reading, 'add', 'edit', 'move'].sort());
    const title = unique('Trip');
    const other = unique('Packing');

    expect(await refused('add', { page: title, blocks: [{ text: 'x' }] })).toContain('newPage');
    expect(await refused('read', { page: title })).toContain('No page titled');

    await use('add', {
        page: title,
        newPage: true,
        blocks: [
            { text: 'Before' },
            { text: `See [[${other}]]`, depth: 1 },
            { text: 'two\nlines', depth: 2 },
            { text: 'Tickets', depth: 1 },
            { text: 'After' },
        ],
    });
    const outline = await use('read', { page: title });
    expect(outline.replace(/\[[0-9a-f]+\]/g, '[]')).toBe([
        '- [] Before',
        `  - [] See [[${other}]]`,
        '    - [] two',
        '      | lines',
        '  - [] Tickets',
        '- [] After',
    ].join('\n'));
    expect(await use('read', { page: title, depth: 1 })).toMatch(/Before\n {2}\(2 more under it\)/);
    expect(await use('read', { block: uidOf(outline, 'See') })).toMatch(/^- \[.+\] See .+\n {2}- \[.+\] two\n {4}\| lines$/);

    // In parts.
    const part = await use('read', { page: title, limit: 2 });
    const rest = await use('read', { page: title, limit: 200, cursor: part.split('cursor: ')[1] });
    expect(part).not.toContain('After');
    expect(rest).toMatch(/^ {4}- \[.+\] two/);

    // Beside and under what is there.
    await use('add', { block: uidOf(outline, 'After'), where: 'before', blocks: [{ text: 'Between' }, { text: 'Between too' }] });
    await use('move', { uid: uidOf(outline, 'Tickets'), block: uidOf(outline, 'After') });
    expect((await use('read', { page: title })).replace(/ *- \[[0-9a-f]+\] /g, '')).toBe(
        `Before\nSee [[${other}]]\ntwo\n      | lines\nBetween\nBetween too\nAfter\nTickets`);
    expect(await refused('move', { uid: uidOf(outline, 'Tickets'), page: title, where: 'after' })).toContain('needs a `block`');

    // Whoever has the graph open sees it, and what they write is not written over.
    await page.goto(`/#/page-t/${encodeURIComponent(title)}`);
    await expect(exactBlock(page, 'Between')).toBeVisible();
    const between = uidOf(await use('read', { page: title }), 'Between');
    await use('edit', { block: between, was: 'Between', text: 'Changed' });
    await expect(exactBlock(page, 'Changed')).toBeVisible();
    expect(await refused('edit', { block: between, was: 'Between', text: 'Lost' })).toBe('Not saved. The block has another text now:\nChanged');

    expect(await use('what_links_here', { page: other })).toContain(`in: ${title} > Before`);
    expect(await use('what_links_here', { page: title })).toBe('Nothing links here.');
    expect(await refused('what_links_here', { page: unique('None') })).toContain('No page titled');
    expect(await use('look_around', { page: title })).toContain(`- ${title} -> ${other}`);
    const found = await use('find', { text: title.toUpperCase() });
    expect(found).toContain(`Pages:\n- ${title}`);
    expect(await use('find', { text: other })).toContain(`See [[${other}]]\n  in: ${title} > Before`);

    const history = await use('page_history', { page: title });
    expect(history).toContain('by E2E Test');
    const first = Number(/- (\d+):[^\n]*$/.exec(history)![1]);
    expect(await use('read', { page: title, change: first })).not.toContain('Changed');
    expect(await refused('read', { block: between, change: first })).toBe('`change` goes with `page`.');

    // A day has one title. The check says it instead of making a second page for the day.
    expect(await refused('add', { page: 'March 5, 2031', newPage: true, blocks: [{ text: 'x' }] })).toContain('"March 05, 2031"');
});

test.describe('behind a connection that loses answers', () => {
    test.use({
        athensUrl: async ({ baseURL }, use) => {
            // Passes everything on, and cuts the connection instead of answering a change.
            const lossy = createServer(async (request, response) => {
                const body = Buffer.concat(await request.toArray());
                const answer = await fetch(new URL(request.url!, baseURL), {
                    method: request.method!,
                    headers: { authorization: request.headers.authorization!, 'content-type': 'application/json' },
                    body: request.method === 'POST' ? body : null,
                });
                if (request.method === 'POST') return void request.socket.destroy();
                response.writeHead(answer.status, { 'content-type': answer.headers.get('content-type') ?? '' });
                response.end(await answer.text());
            });
            await once(lossy.listen(0), 'listening');
            await use(`http://localhost:${(lossy.address() as AddressInfo).port}`);
            lossy.close();
        },
    });

    test('an agent learns that a change may be made, and it is made once', async ({ agent }) => {
        const { use, refused } = await agent('write');
        const title = unique('Lost');
        expect(await refused('add', { page: title, newPage: true, blocks: [{ text: 'Only once' }] })).toContain('It is not known');
        expect((await use('read', { page: title })).match(/Only once/g)).toHaveLength(1);
    });
});

test('an agent with a token that can only read has no tools that write', async ({ agent }) => {
    const { names, refused } = await agent('read');
    expect(names).toEqual(reading);
    await expect(refused('add', { page: 'Any', newPage: true, blocks: [{ text: 'x' }] })).rejects.toThrow('not found');
});

test('an agent of the newest protocol is served too', async ({ agent }) => {
    const { names } = await agent('read', { versionNegotiation: { mode: 'auto' } });
    expect(names).toEqual(reading);
});

test('nobody gets in without a token of Athens', async ({ mcpUrl }) => {
    for (const authorization of ['', 'Bearer athens_pat_wrong']) {
        const response = await fetch(mcpUrl, { method: 'POST', headers: { authorization } });
        expect(response.status).toBe(401);
        expect(response.headers.get('WWW-Authenticate')).toMatch(/^Bearer/);
    }
    expect((await fetch(new URL('/health', mcpUrl))).status).toBe(200);
});

test.describe('with a provider that gives access', () => {
    test.use({ settings: { PUBLIC_URL: 'https://athens.example.com/mcp', OIDC_ISSUER: 'https://idp.example.com' } });

    test('whoever comes without a token learns where to get in', async ({ mcpUrl }) => {
        const refusal = await fetch(mcpUrl, { method: 'POST' });
        expect(refusal.status).toBe(401);
        const address = /resource_metadata="([^"]+)"/.exec(refusal.headers.get('WWW-Authenticate')!)![1];
        expect(address).toBe('https://athens.example.com/.well-known/oauth-protected-resource/mcp');
        const metadata = await (await fetch(new URL(new URL(address).pathname, mcpUrl))).json();
        expect(metadata).toMatchObject({
            resource: 'https://athens.example.com/mcp',
            authorization_servers: ['https://idp.example.com'],
            scopes_supported: ['read', 'write'],
        });
    });

    test('a token of Athens works as before', async ({ agent }) => {
        expect((await agent('read')).names).toEqual(reading);
    });
});
