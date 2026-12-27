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

/** The API of the Athens at `url`, for whoever has `token`. */
export const connect = (url: string, token: string): Athens =>
    createClient<paths>({
        baseUrl: url,
        headers: { Authorization: `Bearer ${token}` },
        fetch: request => fetch(request, { signal: AbortSignal.timeout(60_000) }),
    });

/** The body of an answer. Throws `Refused` when it is a problem. */
export const body = async <T>(answer: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> => {
    const { data, error, response } = await answer;
    if (response.ok) return data as T;
    const { detail } = (typeof error === 'object' && error !== null ? error : {}) as { detail?: string };
    throw new Refused(response.status, detail ?? `Athens answered ${response.status}.`);
};

type Operation = Schemas['Operation'];

/** Makes a change, once, also when the first answer does not say whether it is made. */
export const change = async (athens: Athens, ops: Operation[]) => {
    const request = { body: { id: crypto.randomUUID(), ops } };
    try {
        return await body(athens.POST('/api/v1/ops', request));
    } catch (error) {
        if (error instanceof Refused && error.status !== 503) throw error;
        return await body(athens.POST('/api/v1/ops', request));
    }
};
