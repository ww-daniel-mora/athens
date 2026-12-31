# AI agents

`mcp/` is a server for the [Model Context Protocol](https://modelcontextprotocol.io). It lets
an AI agent, like Claude Code, read and change your graph through the [API](API.md).

## Start

With the Helm chart, set `mcp.enabled`. With the ingress of the chart, the server is then at
`/mcp`, under the address of Athens. If something in front of Athens asks people to sign in,
let `/mcp` through: an agent cannot sign in there, and the server refuses everyone without a
valid token.

Without the chart, start the image `ghcr.io/ww-daniel-mora/athens-mcp`, or run it from this
repository with Node 22.18 or later:

```sh
yarn --cwd mcp install
ATHENS_URL=http://localhost:3010 PORT=3020 yarn --cwd mcp start
```

Then make a token in Athens, under Settings, AI agents. With one that can only read, the
agent gets no tools that write. For Claude Code:

```sh
claude mcp add --transport http athens http://localhost:3020/mcp --header "Authorization: Bearer $ATHENS_TOKEN"
```

An agent can do what its token can, and what it writes is in the history under your name.
A graph can hold text from others that tries to give an agent orders. Give a token that can
only read to an agent that also reads what you do not trust, or that can send things
elsewhere.

## Ask, in Athens itself

Ask in the search box answers questions with the language model of the installation, and looks
things up through this server. Set `languageModel.ask` in the chart. Without the chart, set `:ask? true`
and `:mcp-url` in `:language-model`. It works in the graphs that you open to agents, and only reads.

A question that is in no page title is asked by itself, one second after the last key. So the model
gets it, and the notes that fit, before anybody presses Enter.

## Several graphs

An agent works in the graphs that you open to it, under Settings, AI agents. The
first graph is open to agents from the start, and every other one is closed. The choice for a
graph is about all your tokens and agents, and nobody else's.

Every tool takes the name or the uid of a graph. An agent can leave it out while only one graph
is open to it. With several, a tool that gets none does nothing and answers with the graphs to
choose from.

## Let the Claude apps in

The Claude apps on the web and on phones take no token. They ask for access with OAuth, from
the OpenID Connect provider that Athens already uses for signing in. You need such a
provider, an account that is connected to it, and an `/mcp` that can be reached from the
internet.

1. Register a client for the agent with the provider:
   - a public client with PKCE (`S256`) and the grants `authorization_code` and `refresh_token`,
   - the redirect address `https://claude.ai/api/mcp/auth_callback`,
   - the scopes `read` and `write`, and `offline_access` so that the agent stays signed in,
   - access tokens that are JWTs, for the audience `https://<your Athens>/mcp`.
2. Add `:resource "https://<your Athens>/mcp"` to the `:oidc` configuration of Athens, and
   restart it.
3. Give the MCP server the same address, letter for letter, as `PUBLIC_URL`, and the `:issuer`
   as `OIDC_ISSUER`. In the Helm chart these are `mcp.oauth.publicUrl` and `mcp.oauth.issuer`.
4. If something in front of Athens asks people to sign in, let `/mcp` and
   `/.well-known/oauth-protected-resource/mcp` through.
5. In Claude, add a connector with that address, and the id of the client under the advanced
   settings.

The provider asks you to agree, and shows whether the agent wants to read or to write.
Tokens of Athens work next to this. When an agent is refused, the log of Athens says why. [OIDC design](OIDC_DESIGN.md) says what Athens checks.

## See and disconnect an agent

**Settings > AI agents** shows the agents that you let in through the provider, and when each last used Athens. An
agent that stays away for 30 days leaves the list. Athens doesn't learn when you disconnect an agent, so
one can stay in the list for a while. For a token, the list of tokens shows when it was last used.

To disconnect an agent:

- **An agent with a token of Athens:** revoke the token in **Settings > AI agents**. It stops at once.
- **An agent that you let in through the provider:** disconnect Athens in the agent, for example under the connectors in the
  settings of Claude. If your provider lists connected apps, end the access there too. Access that is taken back ends when
  the current access token does, often after an hour.

To keep every agent out of a graph right now, choose **Nothing** for the graph in **Settings > AI agents**.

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

Every tool that reads a graph answers with one list. It takes `limit`, how many to answer with,
and `cursor`. An answer that is not the end of the list says so and has the cursor for what
follows. `graphs` answers with all graphs at once.

No tool deletes anything, and none knows accounts.
