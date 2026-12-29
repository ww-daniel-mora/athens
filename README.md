# Athens

Athens is a self-hosted knowledge graph that several people edit at the same
time. You write in outlines. Pages and blocks link to each other, and queries
collect them into lists, tables, and boards.

Athens runs in the browser. The server keeps the graph on your own machine.

## Install

Athens installs on Kubernetes with Helm, together with the [Fluree](https://flur.ee) server
that keeps the graph:

```sh
helm install athens oci://ghcr.io/ww-daniel-mora/charts/athens --devel --namespace athens --create-namespace
```

[Install Athens on Kubernetes](https://ww-daniel-mora.github.io/athens/get-started/kubernetes/) has
ready-made setups with dictation, search by meaning and a language model. The [chart's README](helm/athens/README.md) lists the settings.

## Documentation

- [Athens documentation](https://ww-daniel-mora.github.io/athens/): installing Athens and setting
  it up, with recipes for dictation. `website/` has its pages.
- [Library reference](https://ww-daniel-mora.github.io/athens/library/): the public
  functions of each internal library.
- [Components](https://ww-daniel-mora.github.io/athens/storybook/): some parts of the screen, each in
  its states.
- [HTTP API](docs/API.md): reading and writing the graph from other programs.
- [AI agents](docs/MCP.md): letting an agent use the graph, over the Model Context Protocol.
- [Code layout](docs/CODE_LAYOUT.md): where each part of the code lives.
- [Principles](docs/PRINCIPLES.md) and [security](SECURITY.md).

## Develop

You need Java 25, the Clojure CLI, Node.js, Yarn and Docker.

```sh
yarn install
yarn client:dev-build
yarn server:fluree       # keeps running; go on in another terminal
scripts/test-server.sh
```

The last command serves Athens at http://localhost:3000 with a temporary graph.

## Credits

[Athens Research](https://github.com/athensresearch/athens) and its contributors
and sponsors created Athens. This repository is a fork of their work, under the
[Eclipse Public License 1.0](LICENSE).
