# 30. Ask looks up first, and a model answers from that

Date: 2026-12-30

## Status

Accepted.

## Context

People want to ask their notes a question and get an answer, not only a list of blocks. Agents
can do that already over MCP ([20](0020-the-provider-gives-programs-access-and-athens-checks-it.md)), with
whatever model somebody pays for. Ask is the same inside Athens, for any model that speaks
OpenAI's API.

There are two ways to let a model answer from notes. The model can plan its own lookups with
tools, or the program looks up what fits and the model only reads. Both were tried with 41
made-up pages:

| Model | Athens looks up | The model plans |
|---|---|---|
| Qwen3 4B | 12 of 15 right | 3 of 9 |
| Qwen3.5 4B | 11 of 15 | 8 of 10 |
| Qwen3.5 9B | 13 of 15 | 5 of 10 |

Free to go on after a first answer, the models did so in 0 to 3 of 20 questions. Told to, Qwen3.5 4B
corrected 2 of its 3 wrong answers.

## Decision

- Athens looks up first: the closest blocks, their pages, the pages that those link to, and what
  links to a page that the question names. The model answers from that in a few sentences.
- The model is told what "the graph" is, and gets an overview with each question: the name of the
  graph and its 25 pages with the most links. When a question names nothing in particular, such as
  "Tell me about the graph", Athens looks up the main pages instead of the closest blocks. Those would only
  have the same words, like a note about the graph of a function.
- **Look further** lets the model go on from its answer with the tools. It is a button, because
  it takes longer, and because small models do not know when they need it. The model is told how to
  explore then: find blocks, find pages, read them, and see what links to them.
- Athens looks things up as a client of its own MCP server. So there is one description of the
  tools, and what an agent may see is what Ask may see. A graph that somebody closed to agents
  has no Ask for them.
- For the time of a request, Athens lends itself a token that can only read. It is in memory and
  in no list. Athens fills in the graph, so the model can neither choose another one nor change
  a note.
- The model sees blocks with numbers and answers with those. Athens turns the numbers into uids and drops
  one that is for no block. A small model copies a number right, and a uid wrong.
- The page shows an answer as text only. A link or a picture that a note talked the model
  into would carry something out of the graph.
- Every answer says which model wrote it, that it can be wrong, and from which blocks it is.
- Search and Ask are one box and one list, as decided in
  [31](0031-one-box-finds-pages-and-answers-questions.md). Without a language model nothing in the
  app mentions Ask.
- Ask has a switch of its own (`languageModel.ask`) and is off by itself, as it sends notes to the
  model.

## Consequences

Ask needs the MCP server, and is much better with the search by meaning. Without that it looks for the
longest words of the question.

The language model gets the question and about 12,000 characters of notes for the first answer, and up
to about 23,000 when it looks further. Both fit in the 8192 tokens of the model in the chart.

All small models that were tried make mistakes with sums and with notes that contradict each other.

Athens keeps no questions and no answers. There are no follow-up questions, and Ask
answers from one graph at a time.
