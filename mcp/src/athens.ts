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

/** The API of the Athens at `url`, for whoever has `token`. */
export const connect = (url: string, token: string): Athens =>
    createClient<paths>({
        baseUrl: url,
        headers: { Authorization: `Bearer ${token}` },
        fetch: request => fetch(request, { signal: AbortSignal.any([request.signal, AbortSignal.timeout(patience)]) }),
    });

/** The body of an answer. Throws `Refused` when it is a problem. */
export const body = async <T>(answer: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> => {
    const { data, error, response } = await answer;
    if (response.ok) return data as T;
    const { detail } = (typeof error === 'object' && error !== null ? error : {}) as { detail?: string };
    throw new Refused(response.status, detail ?? `Athens answered ${response.status}.`);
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
