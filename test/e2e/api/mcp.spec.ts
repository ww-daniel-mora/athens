// The MCP server in `mcp/`, as an agent has it: its own process, reached with the official
// client, next to an Athens with nothing in front of it.
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createServer, type IncomingHttpHeaders } from 'node:http';
import type { AddressInfo } from 'node:net';
import { createInterface } from 'node:readline';
import { Client, StreamableHTTPClientTransport } from '@modelcontextprotocol/client';
import { expect, test as base } from '@playwright/test';
import { exactBlock, waitForBoot } from '../utils';

const unique = (name: string) => `${name} ${Date.now().toString(36)}${Math.random().toString(36).slice(2, 6)}`;

type Agent = {
    names: string[];
    /** The names of what each tool takes. */
    takes: Map<string, string[]>;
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
            const { tools } = await client.listTools();
            return {
                names: tools.map(({ name }) => name).sort(),
                takes: new Map(tools.map(({ name, inputSchema }) => [name, Object.keys(inputSchema.properties ?? {})])),
                use: (name, args) => call(false, name, args),
                refused: (name, args) => call(true, name, args),
            };
        });
        await Promise.all(clients.map(client => client.close()));
    },
});

type Pass = (url: URL) => Promise<Response>;

/** An address that answers what `answer` gives, or nothing for undefined. `pass` asks the server at `target`. */
const proxied = async (
    target: string,
    answer: (url: URL, pass: Pass, method: string, headers: IncomingHttpHeaders) => Promise<Response | 'cut' | undefined>,
    use: (url: string) => Promise<void>,
) => {
    const proxy = createServer(async (request, response) => {
        const body = Buffer.concat(await request.toArray());
        const pass: Pass = url => fetch(url, {
            method: request.method!,
            headers: { authorization: request.headers.authorization!, 'content-type': 'application/json' },
            body: request.method === 'POST' ? body : null,
        });
        const answered = await answer(new URL(request.url!, target), pass, request.method!, request.headers);
        if (answered === undefined) return;
        if (answered === 'cut') return void request.socket.destroy();
        response.writeHead(answered.status, { 'content-type': answered.headers.get('content-type') ?? '' });
        response.end(await answered.text());
    });
    await once(proxy.listen(0), 'listening');
    await use(`http://localhost:${(proxy.address() as AddressInfo).port}`);
    proxy.closeAllConnections();
    proxy.close();
};

const reading = ['find', 'graphs', 'links', 'page_history', 'pages', 'read', 'what_links_here'];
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

    // What an agent gets wrong easily, it learns to put right from the answer.
    const both = `Send the same with \`block\`: "${between}" and no page.`;
    const uidAsPage = `"${between}" is the uid of a block and not the title of a page. Give it as \`block\`.`;
    expect(await refused('read', { page: title, block: between })).toContain(both);
    expect(await refused('read', { pages: [title], block: between })).toContain(both);
    expect(await refused('what_links_here', { page: title, block: between })).toContain(both);
    expect(await refused('read', { page: between })).toBe(uidAsPage);
    expect(await refused('what_links_here', { page: between })).toBe(uidAsPage);
    expect(await refused('read', {})).toContain('Give one of');

    expect(await use('what_links_here', { page: other })).toContain(`in: ${title} > Before`);
    expect(await use('what_links_here', { page: title })).toBe('Nothing links here.');
    expect(await refused('what_links_here', { page: unique('None') })).toContain('No page titled');
    expect(await use('links', { page: title })).toBe(`- ${title} -> ${other}`);
    expect(await use('pages', { page: title })).toContain(`- ${other} (0 on it, 1 link to it, 1 away)`);
    expect(await use('pages', { text: title.toUpperCase() })).toMatch(new RegExp(`^- ${title} \\(\\d on it, 0 link to it\\)$`));
    expect(await use('pages', { text: unique('None') })).toBe('No page fits.');
    expect(await refused('find', { text: 'x', like: 'y' })).toBe('Give either `text` or `like`.');
    expect(await refused('find', { like: 'packing' })).toContain('no search by meaning');
    expect(await use('find', { text: unique('None') })).toBe('No block fits.');
    expect(await use('find', { text: other })).toContain(`See [[${other}]]\n  in: ${title} > Before`);

    const history = await use('page_history', { page: title });
    expect(history).toContain('by E2E Test');
    const first = Number(/- (\d+):[^\n]*$/.exec(history)![1]);
    expect(await use('read', { page: title, change: first })).not.toContain('Changed');
    expect(await refused('read', { block: between, change: first })).toBe('`change` goes with `page`.');

    // A day has one title. The check says it instead of making a second page for the day.
    expect(await refused('add', { page: 'March 5, 2031', newPage: true, blocks: [{ text: 'x' }] })).toContain('"March 05, 2031"');
});

test('an agent reads several pages at once, in the order that it asks for', async ({ agent }) => {
    const { use, refused } = await agent('write');
    const [later, sooner, empty] = [unique('B'), unique('A'), unique('Empty')];
    await use('add', { page: later, newPage: true, blocks: [{ text: `about [[${empty}]]` }, { text: 'under', depth: 1 }] });
    await use('add', { page: sooner, newPage: true, blocks: [{ text: 'one' }] });
    expect((await use('read', { pages: [later, empty, sooner] })).replace(/\[[0-9a-f]+\]/g, '[]')).toBe([
        `# ${empty}`, 'The page is empty.', '',
        `# ${later}`, `- [] about [[${empty}]]`, '  - [] under', '',
        `# ${sooner}`, '- [] one',
    ].join('\n'));
    expect(await use('read', { pages: [empty] })).toBe(`# ${empty}\nThe page is empty.`);

    const none = unique('None');
    expect(await refused('read', { pages: [later, none] })).toBe(`No page titled "${none}".`);
    expect(await refused('read', { page: later, pages: [sooner] })).toContain('Give one of');
    expect(await refused('read', { pages: [later, sooner], change: 1 })).toBe('`change` goes with `page`.');
});

test('no tool cuts a list short without a way to go on', async ({ agent }) => {
    const { names, takes, use } = await agent('read');
    const { use: write } = await agent('write');
    const mark = unique('Long');
    const titles = ['a', 'b', 'c'].map(name => `${mark} ${name}`);
    for (const title of titles) {
        await write('add', {
            page: title,
            newPage: true,
            blocks: [...titles.map(other => ({ text: `${title} to [[${other}]]` })), { text: 'last', depth: 1 }],
        });
    }
    // A question for each tool that has a list, with more than two in the answer.
    const questions: Record<string, Record<string, unknown>> = {
        find: { text: mark },
        links: { page: titles[0] },
        page_history: { page: titles[0] },
        pages: { text: mark },
        read: { pages: titles },
        what_links_here: { page: titles[0] },
    };
    await write('add', { page: titles[0], blocks: [{ text: 'more' }] });
    await write('add', { page: titles[0], blocks: [{ text: 'even more' }] });

    // `graphs` has no limit and answers with all of them.
    expect(names.filter(name => name !== 'graphs')).toEqual(Object.keys(questions));
    expect(takes.get('graphs')).toEqual([]);
    const items = (text: string) => text.match(/^ *- .*$/gm) ?? [];
    for (const [tool, question] of Object.entries(questions)) {
        expect(takes.get(tool), tool).toEqual(expect.arrayContaining(['limit', 'cursor']));
        const whole = items(await use(tool, { ...question, limit: 500 }));
        expect(whole.length, tool).toBeGreaterThan(2);
        const found: string[] = [];
        for (let cursor: string | undefined, turn = 0; turn === 0 || cursor !== undefined; turn++) {
            expect(turn, tool).toBeLessThan(whole.length);
            const text = await use(tool, { ...question, limit: 1, cursor });
            expect(items(text), tool).toHaveLength(1);
            found.push(...items(text));
            cursor = text.split('this cursor: ')[1];
        }
        expect(found, tool).toEqual(whole);
    }
});

test('an agent works in the graph that it names, as far as the graph is open to it', async ({ page, agent }) => {
    const { use, refused } = await agent('write');
    const name = unique('Garden');
    const headers = { 'X-Requested-With': 'XMLHttpRequest' };
    const { uid } = await (await page.request.post('/api/v1/graphs', { data: { name, color: 'green' }, headers })).json();
    const open = async (access: string) =>
        expect((await page.request.put(`/api/v1/graphs/${uid}/agents`, { data: { access }, headers })).status()).toBe(200);
    const blocks = [{ text: 'Tomatoes' }];
    const title = unique('Seeds');

    expect(await use('graphs', {})).not.toContain(name);
    expect(await refused('read', { graph: uid, page: title })).not.toContain(name);

    await open('write');
    expect(await use('graphs', {})).toContain(name);
    // With several and none named, it does nothing and learns the choices.
    expect(await refused('add', { page: title, newPage: true, blocks })).toContain(name);
    await use('add', { graph: name, page: title, newPage: true, blocks });
    expect(await use('read', { graph: uid, page: title })).toContain('Tomatoes');
    // The list of graphs names the pages that others link to.
    await use('add', { graph: name, page: unique('Plan'), newPage: true, blocks: [{ text: `See [[${title}]]` }] });
    expect(await use('graphs', {})).toMatch(new RegExp(`${name}.*\\n.*\\n  Main pages: .*${title}`));
    expect(await refused('read', { graph: 'Athens', page: title })).toContain('No page titled');

    await open('read');
    expect(await use('read', { graph: name, page: title })).toContain('Tomatoes');
    await refused('add', { graph: name, page: title, blocks });

    // The other tests have one graph to work in.
    await open('none');
    await refused('read', { graph: name, page: title });
});

test.describe('behind a connection that loses answers', () => {
    test.use({
        athensUrl: async ({ baseURL }, use) => {
            // Cuts the connection instead of answering a change.
            await proxied(baseURL!, async (url, pass, method) => {
                const answer = await pass(url);
                return method === 'POST' ? 'cut' : answer;
            }, use);
        },
    });

    test('an agent learns that a change may be made, and it is made once', async ({ agent }) => {
        const { use, refused } = await agent('write');
        const title = unique('Lost');
        expect(await refused('add', { page: title, newPage: true, blocks: [{ text: 'Only once' }] })).toContain('It is not known');
        expect((await use('read', { page: title })).match(/Only once/g)).toHaveLength(1);
    });
});

test.describe('where Athens finds blocks by meaning', () => {
    // Athens has no model here, so the proxy answers what a test says.
    let close: (url: URL) => Response | URL;

    test.use({
        athensUrl: async ({ baseURL }, use) => {
            await proxied(baseURL!, async (url, pass) => {
                if (!url.searchParams.has('like')) return pass(url);
                const answer = close(url);
                return answer instanceof URL ? pass(answer) : answer;
            }, use);
        },
    });

    test('an agent finds blocks with other words, and goes on where the answer ended', async ({ agent }) => {
        const { use, refused } = await agent('write');
        const mark = unique('m');
        await use('add', { page: unique('House'), newPage: true, blocks: [{ text: `Heating ${mark}` }, { text: `The boiler man ${mark}` }] });
        const asked: (string | null)[] = [];
        close = url => {
            asked.push(url.searchParams.get('like'));
            const other = new URL(url);
            other.searchParams.delete('like');
            other.searchParams.set('text', mark);
            return other;
        };
        const question = { like: 'Who repairs the radiators?', limit: 1 };
        const first = await use('find', question);
        const rest = await use('find', { ...question, cursor: first.split('this cursor: ')[1] });
        expect(asked).toEqual([question.like, question.like]);
        expect([first, rest].map(text => /\] (.+) m /.exec(text)![1]).sort()).toEqual(['Heating', 'The boiler man']);
        expect(rest).not.toContain('There is more');

        close = () => Response.json({ detail: 'The search by meaning cannot answer now.' }, { status: 503 });
        expect(await refused('find', question)).toBe('The search by meaning cannot answer now.');
    });
});

test('an agent with a token that can only read has no tools that write', async ({ agent }) => {
    const { names, refused } = await agent('read');
    expect(names).toEqual(reading);
    await expect(refused('add', { page: 'Any', newPage: true, blocks: [{ text: 'x' }] })).rejects.toThrow('not found');
});

test.describe('with an Athens that is listened to', () => {
    let names: (string | undefined)[];

    test.use({
        athensUrl: async ({ baseURL }, use) => {
            names = [];
            await proxied(baseURL!, async (url, pass, _, headers) => {
                if (url.pathname.endsWith('/whoami')) names.push(headers['agent-name'] as string | undefined);
                return pass(url);
            }, use);
        },
    });

    test('an agent says what it is called, in the old protocol once', async ({ agent }) => {
        await (await agent('read')).use('graphs', {});
        expect(names[0]).toBe('mcp.spec');
        expect(names.at(-1)).toBeUndefined();
    });

    test('and in the newest one with each request', async ({ agent }) => {
        await (await agent('read', { versionNegotiation: { mode: 'auto' } })).use('graphs', {});
        expect(names.at(-1)).toBe('mcp.spec');
    });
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
