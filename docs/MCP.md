# AI agents

Athens has a server for the [Model Context Protocol](https://modelcontextprotocol.io) (MCP). With it, an AI
agent, like Claude Code, can read and change your graph.

## Start

1. Start the MCP server.
   - **With the Helm chart:** set `mcp.enabled` to `true`. With the ingress of the chart, the server is at `/mcp`,
     under the address of Athens.
   - **Without the chart:** start the image `ghcr.io/ww-daniel-mora/athens-mcp`, with the address of Athens in
     `ATHENS_URL`. You can also run the server from this repository with Node 22.18 or later:

     ```sh
     yarn --cwd mcp install
     ATHENS_URL=http://localhost:3010 PORT=3020 yarn --cwd mcp start
     ```

2. If a proxy in front of Athens asks people to sign in, let `/mcp` through. The MCP server refuses every request
   without a valid token.
3. In Athens, create a token in **Settings > AI agents**. An agent whose token can only read gets no tools that write.
4. Connect the agent. For Claude Code, put the token in `ATHENS_TOKEN` and run this command with the address of your
   MCP server:

   ```sh
   claude mcp add --transport http athens http://localhost:3020/mcp --header "Authorization: Bearer $ATHENS_TOKEN"
   ```

> [!WARNING]
> An agent may follow instructions that someone else wrote in a note. If you share a graph, let your agents only read
> it. They then can't change your notes, but they can still pass them on.

## Choose the graphs

In **Settings > AI agents**, choose for each graph what your agents may do: **Nothing**, **Read**, or
**Read and write**. The choice applies to all your agents and tokens, and to nobody else's. A token that can only read
never writes, whatever you choose here.

Agents can read and write the first graph from the start. Every other graph starts with **Nothing**.

Each tool takes the name or the uid of a graph. An agent can leave it out while only one graph is open to it. With
several, the tool does nothing and answers with the graphs to choose from.

## Connect the Claude apps

You can't give a token to the Claude apps on the web and on phones. They ask for access with OAuth, from the
OpenID Connect provider that you sign in to Athens with. You need:

- a provider that is [set up in Athens](https://ww-daniel-mora.github.io/athens/configuration/single-sign-on/),
- an Athens account that is connected to it, and
- an `/mcp` that the internet can reach.

To connect the apps:

1. Register a client for the agent with the provider:
   - a public client with PKCE (`S256`) and the grants `authorization_code` and `refresh_token`,
   - the redirect address `https://claude.ai/api/mcp/auth_callback`,
   - the scopes `read` and `write`, and `offline_access` so that the agent stays signed in, and
   - access tokens that are JWTs, for the audience `https://<your Athens>/mcp`.
2. Add `:resource "https://<your Athens>/mcp"` to the `:oidc` configuration of Athens, and restart Athens.
3. Set `PUBLIC_URL` of the MCP server to exactly the same address, and `OIDC_ISSUER` to the `:issuer` of Athens. In the
   Helm chart, these are `mcp.oauth.publicUrl` and `mcp.oauth.issuer`.
4. If a proxy in front of Athens asks people to sign in, let `/mcp` and `/.well-known/oauth-protected-resource/mcp`
   through.
5. In Claude, add a connector with that address. Enter the id of the client in the advanced settings.

Agents with a token still work. If Athens refuses an agent, its log says why. [OIDC design](OIDC_DESIGN.md)
says what Athens checks.

## Turn on Ask

Ask answers questions in the search box of Athens. It uses your language model, which looks things up through the MCP
server. Ask never changes a graph, and it works only in graphs that you opened to agents.

To turn it on, set `languageModel.ask` in the Helm chart. Without the chart, set `:ask? true` and `:mcp-url` in
`:language-model`.

You don't have to press Enter to send a question. If you type a question that isn't in any page title, Athens sends it
to the model one second after your last key, with the notes that fit.

## See and disconnect an agent

**Settings > AI agents** shows the agents that you let in through the provider, and when each last used Athens. An
agent leaves the list after 30 days without use. Athens doesn't learn when you disconnect one, so it can stay in the list
until then. The list of tokens shows when each token was last used.

To disconnect an agent:

- **An agent with a token:** revoke the token in **Settings > AI agents**. The agent loses access at once.
- **An agent that you let in through the provider:** disconnect Athens in the agent, for example under the connectors in
  the settings of Claude. If your provider lists connected apps, end the access there too. The agent loses access when
  its current access token ends, often after an hour.

To keep all your agents out of a graph at once, choose **Nothing** for it in **Settings > AI agents**.

## Tools

| Tool | What it does | Needs a token that can write |
|---|---|---|
| `graphs` | lists the graphs that are open to the agent, whether it can write there, and the pages with the most links to them | |
| `pages` | lists all pages, those with a text in the title, or those around a page | |
| `find` | finds blocks by text, or by what they mean when Athens [has that](API.md#find-blocks-by-what-they-mean) | |
| `read` | reads a page, up to 50 pages or a block as an outline, and a page also as it was before | |
| `what_links_here` | lists the blocks that link to a page or refer to a block | |
| `links` | lists which pages link to which, in the whole graph or around a page | |
| `page_history` | lists the changes to a page | |
| `add` | adds blocks, and a page when asked to | yes |
| `edit` | replaces the text of a block, unless someone changed it since it was read | yes |
| `move` | moves a block with all that is under it | yes |

Each tool that reads a graph answers with one list. `limit` sets how many entries the agent gets. If there are more, the
answer has a `cursor` for the next ones. `graphs` always answers with all graphs.

No tool can delete anything or manage accounts.
