# AI agents

`mcp/` is a server for the [Model Context Protocol](https://modelcontextprotocol.io). It lets
an AI agent, like Claude Code, read and change your graph through the [API](API.md).

## Start

With the Helm chart, set `mcp.enabled`. With the ingress of the chart, the server is then at
`/mcp`, under the address of Athens. If something in front of Athens asks people to sign in, let `/mcp` through: an
agent cannot sign in there, and the server refuses everyone without a token of Athens.

Without the chart, start the image `ghcr.io/ww-daniel-mora/athens-mcp`, or run it from this
repository with Node 22.18 or later:

```sh
yarn --cwd mcp install
ATHENS_URL=http://localhost:3010 PORT=3020 yarn --cwd mcp start
```

Then make a token in Athens, under Settings, API access. With one that can only read, the
agent gets no tools that write. For Claude Code:

```sh
claude mcp add --transport http athens http://localhost:3020/mcp --header "Authorization: Bearer $ATHENS_TOKEN"
```

An agent can do what its token can, and what it writes is in the history under your name.
A graph can hold text from others that tries to give an agent orders. Give a token that can
only read to an agent that also reads what you do not trust, or that can send things
elsewhere.

## Tools

| Tool | What it does | Needs a token that can write |
|---|---|---|
| `find` | finds pages by title and blocks by text | |
| `read` | reads a page or a block as an outline, also as it was before | |
| `what_links_here` | lists the blocks that link to a page or refer to a block | |
| `look_around` | lists the pages a few links away, and their links | |
| `page_history` | lists the changes to a page | |
| `add` | adds blocks, and a page when asked to | yes |
| `edit` | replaces the text of a block, unless someone changed it since it was read | yes |
| `move` | moves a block with all that is under it | yes |

No tool deletes anything, and none knows accounts.
