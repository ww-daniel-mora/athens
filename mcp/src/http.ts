import {
    createMcpHandler, getOAuthProtectedResourceMetadataUrl, OAuthError, OAuthErrorCode, requireBearerAuth,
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

/** Asks Athens about a token, at each request, so one that is revoked stops working at once. */
const verifier = (athensUrl: string): OAuthTokenVerifier => ({
    async verifyAccessToken(token) {
        try {
            const { uid, access } = await body(connect(athensUrl, token).GET('/api/v1/whoami', {}));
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
    const gate = requireBearerAuth({ verifier: verifier(athensUrl), ...(metadataUrl && { resourceMetadataUrl: metadataUrl }) });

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
