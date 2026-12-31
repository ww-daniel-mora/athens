import createClient, { type Client } from 'openapi-fetch';
import type { components, paths } from '../../docs/openapi.d.ts';

export type Athens = Client<paths>;
export type Schemas = components['schemas'];

/** Something that Athens refused, in words for whoever asked. */
export class Refused extends Error {
    readonly status: number;
    constructor(status: number, detail: string) {
        super(detail);
        this.status = status;
    }
}

/** Longer than this Athens is not waited for. A client waits 60 seconds, and a change is sent twice. */
const patience = 25_000;

/** The API of the Athens at `url`, for whoever has `token`. Athens shows people the `name` of the agent. */
export const connect = (url: string, token: string, name?: string): Athens =>
    createClient<paths>({
        baseUrl: url,
        headers: { Authorization: `Bearer ${token}`, ...(name && { 'Agent-Name': encodeURIComponent(name) }) },
        fetch: request => fetch(request, { signal: AbortSignal.any([request.signal, AbortSignal.timeout(patience)]) }),
    });

type Answer<T> = Promise<{ data?: T; error?: unknown; response: Response }>;

const read = async <T>(answer: Answer<T>): Promise<T> => {
    const { data, error, response } = await answer;
    if (response.ok) return data as T;
    const { detail } = (typeof error === 'object' && error !== null ? error : {}) as { detail?: string };
    throw new Refused(response.status, detail ?? `Athens answered ${response.status}.`);
};

type List<T> = { data: T[]; meta: { nextCursor: string | null } };

/** The body of an answer. Throws `Refused` when it is a problem. A list needs `part` or `all`, which know its cursor. */
export const body = <T>(answer: Answer<T>) =>
    read(answer) as Promise<T extends List<unknown> ? 'This is a list. Read it with `part` or `all`.' : T>;

/** What `show` makes of one part of a list, and how to go on when there is more. An empty list is `none`. */
export const part = async <T>(
    cursor: string | undefined,
    answer: Answer<List<T>>,
    none: string,
    show: (items: T[]) => string | Promise<string>,
): Promise<string> => {
    const { data, meta: { nextCursor } } = await read(answer);
    const text = data.length > 0 ? await show(data) : cursor === undefined ? none : 'Nothing more.';
    return nextCursor === null ? text
        : `${text}\n\nThere is more. Ask again with everything the same and this cursor: ${nextCursor}`;
};

/** All of a list, however long. `ask` asks for what follows a cursor. */
export const all = async <T>(ask: (cursor: string | undefined) => Answer<List<T>>): Promise<T[]> => {
    const found: T[] = [];
    let cursor: string | undefined;
    do {
        const { data, meta } = await read(ask(cursor));
        found.push(...data);
        cursor = meta.nextCursor ?? undefined;
    } while (cursor !== undefined);
    return found;
};

export type Graph = Schemas['Graph'];

/** The graphs that the agents of a person may use. */
export type Graphs = {
    list: () => Promise<Graph[]>;
    /** The API of the graph with this uid or name. Without one, that of the only graph there is. */
    open: (graph: string | undefined) => Promise<Athens>;
};

const named = ({ name, uid }: Graph) => `"${name}" (${uid})`;

/** What is asked each time, as a person can shut their agents out of a graph at any moment. */
export const graphsOf = (url: string, token: string): Graphs => {
    const list = () => all(cursor => connect(url, token).GET('/api/v1/graphs', { params: { query: { limit: 1000, cursor } } }));
    const open = async (wanted: string | undefined) => {
        const mine = await list();
        if (mine.length === 0) {
            throw new Refused(403, 'No graph is open to agents. Whoever you work for can change that in Athens, in the settings of a graph.');
        }
        const choices = `These are open to you: ${mine.map(named).join(', ')}.`;
        const same = (a: string, b: string) => a.toLowerCase() === b.trim().toLowerCase();
        const found = wanted === undefined ? mine
            : mine.some(({ uid }) => uid === wanted) ? mine.filter(({ uid }) => uid === wanted)
                : mine.filter(({ name }) => same(name, wanted));
        if (found.length === 0) throw new Refused(404, `There is no graph "${wanted}" for you. ${choices}`);
        if (found.length > 1) {
            throw new Refused(400, wanted === undefined
                ? `Nothing was done. Say with \`graph\` which one you mean. ${choices}`
                : `Several graphs are called "${wanted}". Give the uid of the one you mean. ${choices}`);
        }
        return connect(new URL(found[0]!.address.slice(1), `${url.replace(/\/+$/, '')}/`).href.replace(/\/$/, ''), token);
    };
    return { list, open };
};

type Operation = Schemas['Operation'];

const isRefusal = (error: unknown) => error instanceof Refused && error.status < 500;

/** Makes a change. It is sent again when no answer says whether it is made: with one id it is made once. */
export const change = async (athens: Athens, ops: Operation[]) => {
    const send = () => body(athens.POST('/api/v1/ops', { body: { id, ops } }));
    const id = crypto.randomUUID();
    try {
        return await send().catch(error => {
            if (isRefusal(error)) throw error;
            return send();
        });
    } catch (error) {
        if (isRefusal(error)) throw error;
        console.error('Athens did not say whether a change is made:', error);
        throw new Refused(503, 'It is not known whether this change was made. Read the place again before you repeat it.');
    }
};
