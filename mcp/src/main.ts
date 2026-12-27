import { createServer } from 'node:http';
import { toNodeHandler } from '@modelcontextprotocol/node';
import { handler } from './http.ts';

const { ATHENS_URL, PORT = '3020', PUBLIC_URL, OIDC_ISSUER } = process.env;
if (!ATHENS_URL) {
    console.error('Set ATHENS_URL to the address of Athens, like http://localhost:3010.');
    process.exit(1);
}
if (!PUBLIC_URL !== !OIDC_ISSUER) {
    console.error('PUBLIC_URL and OIDC_ISSUER go together: set both, or neither.');
    process.exit(1);
}
const provider = PUBLIC_URL && OIDC_ISSUER ? { resource: new URL(PUBLIC_URL), issuer: OIDC_ISSUER } : undefined;

const server = createServer(toNodeHandler({ fetch: handler(ATHENS_URL, provider) }));
server.listen(Number(PORT), () => {
    const address = server.address();
    console.log(`Listening on port ${typeof address === 'object' ? address?.port : address}`);
});

for (const signal of ['SIGINT', 'SIGTERM']) {
    process.on(signal, () => {
        server.close(() => process.exit(0));
        server.closeAllConnections();
    });
}
