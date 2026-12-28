# 18. An outside model finds blocks by meaning

Date: 2026-12-27

## Status

Accepted.

## Context

People look for a note with other words than they wrote. A model that turns a text into
a vector finds such notes: texts that mean the same get vectors that are close to each
other. A model needs memory and a runtime of its own, better ones appear often, and some
people want to use an outside service while others must not send their notes anywhere.

## Decision

- Athens has no model. It asks a service in the form of OpenAI's `/v1/embeddings`, which
  many programs and outside services have. The address, the model, the dimensions, the
  prefixes and the key are settings. Without an address the search is off and nothing is
  sent anywhere.
- The vectors are in a ledger of their own beside that of the graph, with `-meaning`
  after its name. They can all be made again, so nobody has to back them up, and the
  ledger of the graph stays the record of what people wrote and nothing else.
- Each vector has a mark of the text that it was made of. A thread compares the marks
  with the graph when that changes, and asks for what differs. It does not follow the
  events, so it cannot miss one, and a restart or a restored graph needs no special case.
- A ledger also says which model, dimensions and prefix it was made with. When a setting
  is another, it is deleted and made again. Athens deletes no ledger that holds anything
  but vectors.
- Athens compares all vectors for each question, with SPARQL. The index of Fluree for
  this cannot be made over HTTP yet.
- The text that is sent for a block has the title of its page and the block above it. What
  Athens keeps in properties for itself is not sent, and neither are notifications.
- The search box shows what is found this way in a group of its own, *Related*, under the
  results of the search for words. It comes when that has answered, so no row moves, and
  has only what those results do not. The server says in the session whether it can search
  by meaning, so a client does not ask in vain.
- An edit never waits for any of this. Without the service, all but this search works.

## Consequences

An installation that turns this on sends the text of all its blocks to the service that
it names, and what people type in the search box. What is found can be some seconds behind the graph, or longer after a change of
the model: a small server makes about 150 vectors in a second.

With 100,000 blocks and 256 dimensions a question takes Fluree about 0.15 s. Fluree, which
also held the graph, took up to 1.3 GB of memory while it saved the vectors. With 384
dimensions that is 0.3 s and 2 GB, and the default model found notes no better, so
256 is the default. Both grow with the graph. Fluree stops when it has no memory left, and
then nobody can edit, so its limit has to fit before this is turned on.

A text that the service cannot take is left out until Athens starts again or the text
changes.
