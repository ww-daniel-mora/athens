import {
    createMcpHandler, OAuthError, OAuthErrorCode, requireBearerAuth, type OAuthTokenVerifier,
} from '@modelcontextprotocol/server';
import { body, connect, Refused } from './athens.ts';
import { athensServer } from './server.ts';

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
                // The tokens of Athens have no end, and the SDK takes none without.
                expiresAt: Math.floor(Date.now() / 1000) + 60,
            };
        } catch (error) {
            if (error instanceof Refused && error.status === 401) {
                throw new OAuthError(OAuthErrorCode.InvalidToken, 'Athens does not know this token.');
            }
            console.error('Athens did not say whose token this is:', error);
            throw error;
        }
    },
});

/** Answers the requests of MCP clients for the Athens at `athensUrl`. */
export const handler = (athensUrl: string) => {
    const mcp = createMcpHandler(
        ({ authInfo }) => athensServer(connect(athensUrl, authInfo!.token), authInfo!.scopes.includes('write')),
        { onerror: error => console.error(error) },
    );
    const gate = requireBearerAuth({ verifier: verifier(athensUrl) });

    return async (request: Request): Promise<Response> => {
        switch (new URL(request.url).pathname) {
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
