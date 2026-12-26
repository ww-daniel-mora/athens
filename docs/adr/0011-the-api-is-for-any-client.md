# The API is for any client, in plain JSON

Anyone can write a front end for Athens from the published reference alone. So the API
has the form that people expect from an HTTP API, whatever language Athens is written
in.

- **One format, JSON.** Names are camelCase, without the namespaces and question marks of
  the code. `athens.lib.wire` converts them at the edge.
- **One form for every list**: `data`, and `meta` with an opaque `nextCursor`. The cursor
  marks a place in the list, so changes to the list meanwhile lose and repeat nothing.
- **One form for every error**: RFC 9457, also for operations.
- **Operations are flat**, with a `type`. `web.api-v1.ops` makes the operation of the
  code from them. A test fails when the code has one that the API does not.
- **The schemas of the routes are the one definition.** They check requests and answers,
  and the reference is made from them. The types that the tests use are made from the
  reference.

## Considered

- **Transit**, which keeps keywords and sets. A client needs a library for it, and has to
  know what a keyword is. For 100,000 blocks it is 4% smaller after
  compression, takes 86 ms to write instead of 54, and 39 ms to read instead of 49.
  Converting the names takes 12 ms. That is no reason to have a format of our own.
- **Converting names in the JSON encoder.** Then the reference, which is made from the
  schemas, has other names than the answers.
- **GraphQL and tRPC.** The first moves the work of a good query to every client. The
  second needs TypeScript on both sides.
