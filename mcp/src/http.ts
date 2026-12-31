import {
    CLIENT_INFO_META_KEY, createMcpHandler, getDisplayName, getOAuthProtectedResourceMetadataUrl, OAuthError, OAuthErrorCode, readRequestBody, requireBearerAuth,
    type OAuthProtectedResourceMetadata, type OAuthTokenVerifier,
} from '@modelcontextprotocol/server';
import { body, connect, graphsOf, Refused } from './athens.ts';
import { athensServer } from './server.ts';

/** Where a client can get access without a token that someone made in Athens. */
export type Provider = {
    /** The address of this server, as clients see it. */
    resource: URL;
    /** The OpenID Connect provider that gives access to it. */
    issuer: string;
};

/** What an agent calls itself. Newer ones say it in each request, others only in the first. */
const agentName = async (request: Request): Promise<string | undefined> => {
    try {
        const read = await readRequestBody(request);
        if (read.tooLarge) return undefined;
        const { params } = JSON.parse(read.text);
        const info = params?._meta?.[CLIENT_INFO_META_KEY] ?? params?.clientInfo;
        const name: unknown = info && getDisplayName(info);
        return typeof name === 'string' ? name.slice(0, 100).toWellFormed() : undefined;
    } catch {
        return undefined;
    }
};

/** Asks Athens about a token, at each request, so one that is revoked stops working at once. */
const verifier = (athensUrl: string, request: Request): OAuthTokenVerifier => ({
    async verifyAccessToken(token) {
        try {
            const { uid, access } = await body(connect(athensUrl, token, await agentName(request)).GET('/api/v1/whoami', {}));
            if (!uid || !access) throw new Error('ATHENS_URL is not the address of an Athens that knows what its tokens may do.');
            return {
                token,
                clientId: uid,
                scopes: access === 'write' ? ['read', 'write'] : ['read'],
                // Athens checks the end of a token. The SDK takes none without.
                expiresAt: Math.floor(Date.now() / 1000) + 60,
            };
        } catch (error) {
            if (error instanceof Refused && error.status === 401) {
                throw new OAuthError(OAuthErrorCode.InvalidToken, 'Athens does not take this token.');
            }
            console.error('Athens did not say whose token this is:', error);
            throw error;
        }
    },
});

/** Tells clients where to ask for access, as RFC 9728 describes it. */
const metadata = ({ resource, issuer }: Provider) => Response.json({
    resource: resource.href,
    resource_name: 'Athens',
    authorization_servers: [issuer],
    scopes_supported: ['read', 'write'],
    bearer_methods_supported: ['header'],
} satisfies OAuthProtectedResourceMetadata, { headers: { 'Access-Control-Allow-Origin': '*' } });

/** Answers the requests of MCP clients for the Athens at `athensUrl`. */
export const handler = (athensUrl: string, provider?: Provider) => {
    const mcp = createMcpHandler(
        ({ authInfo }) => athensServer(graphsOf(athensUrl, authInfo!.token), authInfo!.scopes.includes('write')),
        { onerror: error => console.error(error) },
    );
    const metadataUrl = provider && getOAuthProtectedResourceMetadataUrl(provider.resource);
    const gate = (request: Request) => requireBearerAuth({
        verifier: verifier(athensUrl, request.clone()),
        ...(metadataUrl && { resourceMetadataUrl: metadataUrl }),
    })(request);

    return async (request: Request): Promise<Response> => {
        const { pathname } = new URL(request.url);
        if (provider && pathname === new URL(metadataUrl!).pathname) return metadata(provider);
        switch (pathname) {
            case '/health':
                return new Response('ok');
            case '/mcp': {
                const auth = await gate(request);
                return auth instanceof Response ? auth : mcp.fetch(request, { authInfo: auth });
            }
            default:
                return new Response('Not found', { status: 404 });
        }
    };
};
