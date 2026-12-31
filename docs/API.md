# The Athens API

Any program can read and change an Athens graph over HTTP. Athens' own client uses the
same API for all but live editing, so nothing is kept from other clients.

**The reference is at <https://ww-daniel-mora.github.io/athens/api.html>.** It is made
from [openapi.json](openapi.json), which many tools read: they can make a client for
your language from it. Your own Athens has the same for its version, at
`/api/v1/docs/index.html` and `/api/v1/openapi.json`.

## Start

Make a token in Athens, under Settings, AI agents. Athens shows it once. You choose
whether it can only read, or read and write. No token can change accounts,
invites, tokens or settings: that takes signing in to Athens.

```sh
curl http://localhost:3010/api/v1/pages?limit=2 -H "Authorization: Bearer $ATHENS_TOKEN"
```

```json
{
  "data": [
    {"uid": "a1", "title": "Ideas", "createdAt": "2026-01-31T12:00:00Z", "editedAt": "2026-02-01T09:30:00Z", "linkCount": 3, "childCount": 12},
    {"uid": "b2", "title": "Plan", "createdAt": "2026-01-31T12:05:00Z", "editedAt": null, "linkCount": 0, "childCount": 1}
  ],
  "meta": {"nextCursor": "WyJwYWdlcyIgIlBsYW4iXQ"}
}
```

## Rules

These hold for every route, so after two or three you can guess the rest.

- **Lists** have this one form. `limit` says how many items you want, 50 when you leave
  it out and 1000 at most. For what follows, ask again with `cursor` set to
  `nextCursor`. It is null at the end. A cursor marks a place, not a number of items:
  you miss nothing and see nothing twice when others are added or removed meanwhile.
  One that gets another name while you read a list by name can be missed or come twice.
  Around a centre that is so for a block that is moved, with all that is under it, and for
  a page that gets a link or loses one.
  A cursor is good for the list that it came from only. What is in it can change at any
  time.
- **Single things** are the answer itself, with the same fields wherever they appear.
- **Statuses** are 200 for an answer, 201 for something that was made, and 204, without
  a body, for something that is gone.
- **Errors** are always [problems](https://www.rfc-editor.org/rfc/rfc9457.html). `type`
  is for your program, and `detail` is for people. When the request does not have the
  right form, `errors` says which field is wrong. A name that the route does not know is
  wrong too. Only a body of more than 8 MB is refused, with 413, without a problem.
- **Names** are in camelCase. **Times** are text like `2026-01-31T12:00:00Z`.
- **Names of properties** are what people wrote, so nothing is changed in them.

## Several graphs

A server can hold several graphs. The addresses in this document are those of the first
one. Any other graph has the same addresses after `/g/{uid}`, such as
`/g/k7m2p9q4x8aa/api/v1/pages`, for whoever is in that graph. An access token
works there as far as its owner lets agents in, which is `agentAccess` of the graph: `none`,
`read` or `write`. A new graph starts with `none`.

`GET /graphs` lists the graphs of the person who is signed in, each with its `address`. For a
token it lists the graphs that it can read.

## Read what is around a page or a block

`GET /blocks` with `near`, the title of a page, or `nearBlock`, the uid of a block or a
page, reads what is around that centre. It is a list like all others.

| What you want | Ask for `/api/v1/blocks` with |
|---|---|
| A page with all its blocks | `near=Athens` |
| A block with all that is under it | `nearBlock=b1` |
| The first two levels of a page | `near=Athens&depth=2` |
| Several pages, one after the other | `near=Athens&near=Sparta`, up to 50 |
| A page and the pages one link away | `near=Athens&distance=1` |
| The highest blocks first | `near=Athens&order=nearest` |
| Only the blocks on a page that have a word | `near=Athens&text=bus` |
| A page as it was after a change | `near=Athens&at=17`, with a `seq` from its history |

Each block comes once. `parent` is the uid of what it is under, which comes before it in a
page or a block with all that is under it, and `property` the name of the property that it
is the value of. So you can put the tree together again. When `childCount` is more than the
blocks that you got, `depth` or a filter left them out: ask again with that block as the
centre.

Several pages come in the order in which you name them. When one of them is not there, the
answer is a problem with the status 404 that names it. A page without blocks has nothing in
the list: `GET /pages` with the same `near` and `distance=0` has its `childCount`.

`GET /pages` and `GET /links` take `near` and `distance` as well. `GET /pages?order=links` has the
pages with the most links to them first, which are the main pages of a graph.

## Find blocks by what they mean

`GET /blocks?like=heating+repair` finds blocks that mean something close to the text, also
when they have none of its words, the closest first. `score`, from 0 to 1, says how close
each is. All filters go with it, such as `linksTo` or `editedFrom`, but no centre. A block
that has just been written is found some seconds later.

The list ends where blocks are no longer close enough, which is a setting of the
installation, and without a filter after 1000 blocks at the latest. A block that is edited
while you read the list in parts can be missing or come twice, because it gets another
score.

An installation has this when whoever runs it has set it up. Without it the answer is a
problem with the status 409 and the type `urn:athens:problem:no-search-by-meaning`. When
the service that it needs is away, the status is 503.

## Find the pages that a text mentions

`POST /mentions` tells which pages a text could link to, and changes nothing:

```sh
curl http://localhost:3010/api/v1/mentions \
  -H "Authorization: Bearer $ATHENS_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"text": "The box in the basement is hot, and backups fail."}'
```

```json
{"mentions": [
  {"title": "Home server", "start": 4, "end": 23, "sure": false},
  {"title": "Backup", "start": 36, "end": 43, "sure": true}
]}
```

`sure` is true when the text has a name of the page: its title, or the words that a link in
the graph shows for it. Otherwise the text only says something close to the title, and a
person should look at it before you make a link. An installation without search by meaning
answers with sure ones only.

To link and keep the words, write `[box in the basement][[Home server]]`.

`POST /suggested-pages` takes the same body and tells what in the text could be a new page:

```json
{"pages": [{"title": "Heat pump", "start": 6, "end": 15}]}
```

It leaves out names of pages that are there. A language model finds them, so check them too.
Without one the answer is a problem with the status 404. `pageSuggestionsEnabled` in
`GET /auth/session` tells whether there is one.

`POST /answers` lets a language model answer a question from the notes. It needs the session of
somebody who is signed in, so a token cannot use it: an agent looks things up itself, with its own
model.

```json
{"question": "What did the boiler cost?", "today": "June 30, 2026"}
```

```json
{"text": "It cost 240 euros [1].", "blocks": [{"uid": "b1", "string": "The boiler was 240 euros", "page": {"uid": "p1", "title": "Boiler"}}]}
```

`[1]` is the first of `blocks`. The text is `null` when nothing in the notes fits. With such an
answer as `before`, its `text` and the uids of its `blocks`, the model looks further with the tools of the [MCP server](MCP.md) and answers
again. `ask` in `GET /auth/session` has the name of the model and the computer it runs on, or is
`null` when there is no Ask.

Athens answers one question of a person at a time. A new one stops the one before, which gets the
status 409.

## Change the graph

All changes to pages and blocks are operations. Send up to 500 at once. Athens makes all of
them or none, and everyone who has the graph open sees them at once.

```sh
curl http://localhost:3010/api/v1/ops \
  -H "Authorization: Bearer $ATHENS_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{
    "id": "8c0b1f2e-6f5f-4f0b-9a55-0d7f3a1c2b4d",
    "ops": [
      {"type": "page/new", "title": "From a program"},
      {"type": "block/new", "uid": "hello-1", "position": {"title": "From a program", "relation": "first"}},
      {"type": "block/save", "uid": "hello-1", "string": "Hello, [[Athens]]"}
    ]
  }'
```

You choose the `uid` of a new block. The `id` is a UUID, and you can leave it out. With
it you can send a change again when the answer got lost, and it is made only once. Do
that after a 503, which means that Athens cannot tell whether the change was made.

`block/save` writes over the text that is there. Send the text that you read as `was`, and
Athens answers 409 when the block had another text just before your request.

A page that a text links to, like Athens here, is made when it is not there.

## From a page in the browser

A page that Athens itself serves can use the session cookie instead of a token.
Requests that change something, and those to sign in, then need the header `X-Requested-With: XMLHttpRequest`,
which a page on another site cannot send.
