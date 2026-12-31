# athens

A self-hosted, multiplayer knowledge graph

![Version: 3.0.0-beta.34](https://img.shields.io/badge/Version-3.0.0--beta.34-informational?style=flat-square)  ![AppVersion: 3.0.0-beta.34](https://img.shields.io/badge/AppVersion-3.0.0--beta.34-informational?style=flat-square)

## Install

```sh
helm install athens oci://ghcr.io/ww-daniel-mora/charts/athens --devel --namespace athens --create-namespace
```

This installs Athens and the [Fluree](https://flur.ee) 5 server that keeps its graph.
`--devel` lets Helm choose a beta version. There is no other yet.

On a new installation, open Athens and create the first administrator with the
token from the `athens-bootstrap` secret; the install notes show the command.

Athens runs as one replica: the graph lives in its memory. The volume claims of Athens and of Fluree are kept when the release is uninstalled.

## Ready-made setups

The chart can run more services beside Athens. Each file in [`values/`](values) turns some on:

| File | What it adds | Memory limits together |
|---|---|---|
| none | Athens and Fluree | 5 GiB |
| `dictation.yaml` | Dictation | 6.5 GiB |
| `self-hosted.yaml` | Dictation, search by meaning, and the language model with Ask. No note leaves the cluster. It needs an x86-64 node | 12.5 GiB |

```sh
helm install athens oci://ghcr.io/ww-daniel-mora/charts/athens --devel --namespace athens --create-namespace \
  --values https://raw.githubusercontent.com/ww-daniel-mora/athens/main/helm/athens/values/self-hosted.yaml
```

They run on the processor. The sections below say what each service needs, and how to use an NVIDIA card.

## Fluree

The Fluree server of the chart asks for a token. The chart generates a private key at the first
install, in a secret of the same name as the server, and Athens signs its token with it. A network
policy also lets only Athens reach the server, in clusters that enforce those.

To use a Fluree 5 server of your own, set `fluree.url` to its address. The chart then runs none:

```sh
helm install athens oci://ghcr.io/ww-daniel-mora/charts/athens --devel --namespace athens --create-namespace \
  --set fluree.url=http://fluree:8090
```

If the server asks for a token, name the secret that holds one in
`fluree.existingSecret`. The token must not name a user: Athens decides who may do
what, and Fluree applies its own rules to a named user.

A release that uses your own server cannot change to the one of the chart, which would be
empty. Install a second release, and copy the graph as in [Back up](#back-up).

## Encryption

Athens can encrypt the graph, the vectors of the search by meaning, uploaded files and accounts
on their volumes. You make the key. Keep a copy of it in a safe place, because without the key
nobody can read the notes again:

```sh
openssl rand -base64 32
```

The key has to be in a key service outside the cluster, such as OpenBao or Vault on another
machine, or that of a cloud. A stolen server or disk then does not hold the key. Install the
[Secrets Store CSI Driver](https://secrets-store-csi-driver.sigs.k8s.io/) and the provider for
your key service, and set `encryption.secretProviderClass`. Athens and Fluree get the key as a
file in memory when they start.

The setting covers the Fluree server of the chart. A server of your own and an S3 service have
their own encryption. The steps, and what the setting protects, are in
[Encrypt your data](https://ww-daniel-mora.github.io/athens/configuration/encryption/).

Fluree is not part of Athens and has its own license, the
[Business Source License 1.1](https://github.com/fluree/db/blob/main/LICENSE). You may use it
for your own Athens. You may not sell it as a hosted database.

## Dictation

People can speak instead of type. For this, Athens needs a service that turns speech
into text:

- **Your own.** `transcription.server.enabled=true` starts [whisper.cpp](https://github.com/ggml-org/whisper.cpp)
  beside Athens. No recording leaves the cluster. It downloads about 270 MB from
  huggingface.co each time its pod starts. With the default model it used 600 MB of
  memory, and 4 processor cores took 5 seconds for a recording of 8 seconds.
- **Any other** that speaks OpenAI's API: set `transcription.url`, `transcription.model`
  and, for the key, `transcription.existingSecret`. An outside service hears all that
  people dictate.

Athens keeps no recordings. The [documentation](https://ww-daniel-mora.github.io/athens/integration/speech/introduction/)
has the values for a processor, an NVIDIA card, Groq and OpenAI.

A browser gives a page the microphone only over HTTPS, or on `localhost`. On any other
address Athens does not offer dictation.

## Language model

Athens has no language model inside. Some features need one, behind an address that speaks
OpenAI's API:

| Feature | Setting | What the model gets |
|---|---|---|
| Clean up corrects a block, and Summarize says it in a sentence or two | `languageModel.textCleanup`, on | The blocks that people use them on |
| After a dictation, Athens suggests new pages, for example for a person or a book | `languageModel.pageSuggestions`, off | Every dictated text |
| Ask answers a question from the notes, and says from which blocks | `languageModel.ask`, off. Also needs `mcp.enabled` | Each question, also one that somebody only typed, and the blocks and pages that fit it |

All of them are off until there is a model. An administrator can add a provider in Athens, under
**Settings > Server > AI models**. The [documentation](https://ww-daniel-mora.github.io/athens/integration/language-model/introduction/)
has a page for Anthropic, Google, OpenAI, OpenRouter and Ollama. `languageModel.providers` replaces
the list that Athens suggests there. To set the model with this chart, do one of these:

- **Use a service**, an outside one or your own. Set `languageModel.url`,
  `languageModel.model` and, for the key, `languageModel.existingSecret`.
- **Let this chart run a model.** Set `languageModel.server.enabled`. That is
  [llama.cpp](https://github.com/ggml-org/llama.cpp) with Qwen3 of 4 billion parameters. It
  needs about 4 GB of memory and takes seconds for a text on 4 processor cores. Set
  `languageModel.server.modelUrl` for another model.

Small models lose details: with 3 to 4 billion parameters, some cleaned up texts came back
without something that they said. Undo brings the old text back. For new pages they do
better. In a test with 14 short notes, Qwen3 found 16 of 17 names, and 2 of its other
suggestions were useless.

For Ask, turn on the search by meaning too. Without it, Athens looks for the words of the
question only. Each person has Ask in the graphs that they opened to agents.

A model that thinks before it answers can take longer than `languageModel.timeoutMs`. The
server of this chart does not let it think. In a server of your own, turn that off.

After 5 minutes without a text, the model leaves the memory. The next text then takes some
seconds longer. `languageModel.server.sleepAfterSeconds` changes that.

On an NVIDIA card, with the device plugin for it:

```yaml
languageModel:
  server:
    enabled: true
    image: {tag: server-cuda12-b13741}
    runtimeClassName: nvidia
    extraEnv:
      # Take the driver's own libraries, not the copies in the image.
      - {name: LD_LIBRARY_PATH, value: /usr/lib/x86_64-linux-gnu}
      # Memory of the card to leave free for other programs, in MiB.
      - {name: LLAMA_ARG_FIT_TARGET, value: "1536"}
    resources:
      limits: {nvidia.com/gpu: 1}
```

The model takes about 3.4 GB of the card. What does not fit beside the margin runs on the
processor. The server looks at the free memory only when it loads the model, so a program that
starts later can still find the card full.

On an RTX 2060 with driver 620, with 2.2 GB of the card and the rest on the processor, an answer
took 1 second, and 3 seconds after a pause. The first answer after each start of the pod took 45
seconds.

## Find notes by meaning

Athens can find blocks that mean what you ask for, also when they share no word with it.
The search box shows them under *Related*.
It is off until you name a service that turns texts into vectors:

- **One that this chart runs.** `embeddings.server.enabled=true` starts
  [Text Embeddings Inference](https://github.com/huggingface/text-embeddings-inference)
  beside Athens. It needs about 0.5 GB of memory and an x86-64 node, and downloads the
  model from huggingface.co when it starts. Your notes stay in the cluster.
- **Another one.** `embeddings.url` is the address of any service with OpenAI's
  `/v1/embeddings`, up to and with `/v1`. Set `embeddings.model` and
  `embeddings.dimensions` to one of its models, and `embeddings.existingSecret` to the
  secret with its key. The text of every block goes to that service, and so does what
  people type in the search box.

The vectors are in Fluree, in a ledger with `-meaning` after the name of the graph's. It
needs no backup: Athens makes it again when it is gone.

They take memory in Fluree, which also holds the graph. With 100,000 blocks and 256
dimensions Fluree took up to 1.3 GB while it saved the vectors, and with 384 dimensions 2 GB.
Raise its limit first if yours is lower: without memory Fluree stops, and Athens takes no
edits until it is back.

## Back up

The graph is in Fluree; accounts and uploads are on the volume. This copies the
graph, while Athens runs:

```sh
kubectl --namespace athens exec deploy/athens -- athens-cli save --file /tmp/graph.edn
kubectl --namespace athens cp athens-POD:/tmp/graph.edn graph.edn
```

`athens-cli load` makes a graph from such a file, in a ledger that has none. To
restore over a graph, load into another ledger (`:ledger` in step 4 below) and set
`fluree.ledger` to it.

When the file has events that do not fit the ones before them, `load` writes nothing and
says how many there are and which is the first. Events have to be oldest first. A file that
Athens itself saved can have a few of them, too: `--accept-misfits` loads it as it is.

## Upgrade

### To 3.0.0-beta.8

1. Have everyone stop editing, and wait until all is saved. What is typed in an open page
   during the upgrade is lost.
2. Upgrade the release.
3. Have everyone reload Athens. A page that stayed open is refused and shows the login
   page. Its notice that changes are sent later is wrong, and to log in there does not help.

After a rollback everyone has to reload, too: an open page would not show what others write.

### To 3.0.0-beta.6

The ledger has another format. This version does not start with one of beta.4 or
beta.5, and says so in its log. Copy the graph into a new ledger. The old one stays as it is.

1. Have everyone stop editing. An edit made after the next step is not copied.
2. In a checkout of this version, write the graph to a file, here through
   `kubectl port-forward svc/fluree 8090`, with the token if the server asks for one:
   `FLUREE_TOKEN=... CONFIG_EDN='{:fluree {:url "http://localhost:8090" :ledger "athens"}}' scripts/athens-cli.sh save --file /full/path/to/graph.edn`
3. Load it with the same command, with `load` in place of `save` and a new name for `:ledger`.
4. Both commands print the number of events. They must be the same.
5. Upgrade the release with the new name in `fluree.ledger`.

### To 3.0.0-beta.4

The graph moves from the volume to Fluree, and `fluree.url` is required. A new
version that finds an empty ledger starts a new graph, so copy the graph first:

1. Have everyone stop editing. An edit made after the next step is not copied.
2. Copy the folder with the old log. Its files belong together: the newest edits can
   be in `op-log.sqlite-wal`.
   `kubectl --namespace athens cp athens-POD:/srv/athens/datascript ./datascript`
3. In a checkout of `v3.0.0-beta.3`, write it to a file:
   `scripts/athens-cli.sh save --log /full/path/to/datascript/op-log.sqlite --file /full/path/to/graph.edn`
4. In a checkout of this version, load that into Fluree, here through
   `kubectl port-forward svc/fluree 8090`, with the token if the server asks for one:
   `FLUREE_TOKEN=... CONFIG_EDN='{:fluree {:url "http://localhost:8090" :ledger "athens"}}' scripts/athens-cli.sh load --file /full/path/to/graph.edn`
   `:ledger` is the chart's `fluree.ledger`.
5. Both commands print the number of events. They must be the same.
   `load` also says how many it left out: old logs can have events about accounts.
6. Upgrade the release.

With Docker Compose the folder of step 2 is `./athens-data/datascript`. Save the file
there and load it with
`docker compose run --rm athens athens-cli load --file /srv/athens/datascript/graph.edn`.

A link that was written before its block or page was made can be missing from the
linked references. It is there again once the block with the link is edited.

## Secrets

Passwords and keys are read from existing secrets, never from values.

## Requirements

Kubernetes: `>=1.29.0-0`

## Values

| Key | Type | Default | Description |
|-----|------|---------|-------------|
| affinity | object | `{}` | affinity for scheduling |
| assets.backend | string | `"disk"` | `disk` (the persistent volume) or `s3` |
| assets.s3.accessKeyIdKey | string | `"access-key-id"` | key of the access key ID in the secret |
| assets.s3.bucket | string | `"athens-assets"` | bucket name |
| assets.s3.endpoint | string | `""` | endpoint of an S3-compatible service |
| assets.s3.existingSecret | string | `""` | secret that holds the credentials |
| assets.s3.region | string | `"us-east-1"` | region |
| assets.s3.secretAccessKeyKey | string | `"secret-access-key"` | key of the secret access key in the secret |
| bootstrap.existingSecret | string | `""` | secret holding the token; one is generated when empty |
| bootstrap.tokenKey | string | `"token"` | key of the token in the secret |
| configEdn | string | `""` | replaces the generated CONFIG_EDN |
| embeddings.apiKeyKey | string | `"api-key"` | key of the service's key in the secret |
| embeddings.dimensions | int | `256` | length of a vector, one that the model can make, or `null` to ask for none; shorter ones take less memory in Fluree |
| embeddings.existingSecret | string | `""` | secret that holds the key of the service; none is sent when empty |
| embeddings.minScore | float | `0.25` | from 0 to 1; what is less close to a question is not found |
| embeddings.model | string | `"hotchpotch/bekko-embedding-v1-a25m"` | name of the model; the vectors of all blocks are made again when this, `dimensions` or `textPrefix` changes |
| embeddings.queryPrefix | string | `""` | what the model wants before a question |
| embeddings.server.enabled | bool | `false` | run Text Embeddings Inference with `model` beside Athens, used when `url` is empty; `configEdn` has to name it itself; it downloads the model from huggingface.co when it starts |
| embeddings.server.image.pullPolicy | string | `"IfNotPresent"` | image pull policy |
| embeddings.server.image.repository | string | `"ghcr.io/huggingface/text-embeddings-inference"` | image repository |
| embeddings.server.image.tag | string | `"cpu-1.10"` | image tag; one for `cpu` runs on x86-64 only |
| embeddings.server.maxBatchTokens | int | `512` | how much of a text counts, in tokens, which are words or parts of words; more take much more memory |
| embeddings.server.nodeSelector | object | `{}` | node labels for scheduling |
| embeddings.server.resources | object | `{"limits":{"memory":"1Gi"},"requests":{"cpu":"100m","memory":"512Mi"}}` | requests and limits |
| embeddings.textPrefix | string | `""` | what the model wants before a text of the graph |
| embeddings.url | string | `""` | where the API of an embedding service starts, for example `https://api.example.com/v1`; it gets the text of every block and of every search |
| encryption.keyFile | string | `"key"` | name of the file with the key that the `SecretProviderClass` makes |
| encryption.secretProviderClass | string | `""` | `SecretProviderClass` that gets the key from a key service outside the cluster, such as OpenBao, Vault or a cloud; nothing is encrypted when empty. Needs the Secrets Store CSI Driver. The key is 32 bytes in Base64, as `openssl rand -base64 32` makes it |
| extraEnv | list | `[]` | extra environment variables for the Athens container |
| fluree.existingSecret | string | `""` | secret that holds the token for the server at `url`; none is sent when empty |
| fluree.ledger | string | `"athens"` | ledger of the graph; Athens creates it |
| fluree.server.affinity | object | `{}` | affinity for scheduling |
| fluree.server.cacheMaxMb | int | `512` | how much of the graph Fluree keeps in memory, in MB |
| fluree.server.enabled | bool | `true` | run Fluree beside Athens; used when `url` and `configEdn` are empty. It asks for a token that Athens has, and a network policy lets only Athens reach it |
| fluree.server.existingSecret | string | `""` | secret that holds the private key for the token, 64 hexadecimal digits; one is generated when empty |
| fluree.server.image.pullPolicy | string | `"IfNotPresent"` | image pull policy |
| fluree.server.image.repository | string | `"fluree/server"` | image repository |
| fluree.server.image.tag | string | `"5.0.3"` | image tag |
| fluree.server.nodeSelector | object | `{}` | node labels for scheduling |
| fluree.server.persistence.enabled | bool | `true` | keep the graph on a persistent volume; without one it is lost when the pod stops |
| fluree.server.persistence.size | string | `"20Gi"` | volume size |
| fluree.server.persistence.storageClassName | string | `""` | storage class; the cluster default when empty |
| fluree.server.podSecurityContext | object | `{"fsGroup":1000,"fsGroupChangePolicy":"OnRootMismatch","runAsGroup":1000,"runAsNonRoot":true,"runAsUser":1000,"seccompProfile":{"type":"RuntimeDefault"}}` | security context for the pod |
| fluree.server.privateKeyKey | string | `"private-key"` | key of the private key in the secret |
| fluree.server.resources | object | `{"limits":{"memory":"1536Mi"},"requests":{"cpu":"100m","memory":"256Mi"}}` | requests and limits; search by meaning takes more memory for a large graph |
| fluree.server.tolerations | list | `[]` | tolerations for scheduling |
| fluree.tokenKey | string | `"token"` | key of the token in the secret |
| fluree.url | string | `""` | address of a Fluree 5 server of your own, for example `http://fluree:8090`; the chart runs one when this is empty. Not used with `configEdn` |
| fullnameOverride | string | `""` | replaces the full resource name |
| image.pullPolicy | string | `"IfNotPresent"` | image pull policy |
| image.repository | string | `"ghcr.io/ww-daniel-mora/athens"` | image repository |
| image.tag | string | `""` | image tag; the chart's appVersion when empty |
| imagePullSecrets | list | `[]` | secrets for pulling images from a private registry |
| ingress.annotations | object | `{}` | annotations for the ingress |
| ingress.className | string | `""` | ingress class |
| ingress.enabled | bool | `false` | create an ingress |
| ingress.hosts | list | `[{"host":"chart-example.local","paths":[{"path":"/","pathType":"Prefix"}]}]` | hosts and paths |
| ingress.tls | list | `[]` | TLS secrets and hosts |
| languageModel.apiKeyKey | string | `"api-key"` | key of the key in the secret |
| languageModel.ask | bool | `false` | offer Ask, which answers questions from the notes; the model gets each question and the blocks that fit it. Needs `mcp.enabled` |
| languageModel.existingSecret | string | `""` | secret that holds the key; none is sent when empty |
| languageModel.model | string | `""` | name of the model, which people see under an answer; required with `url`, and else taken from the file name in `server.modelUrl` |
| languageModel.pageSuggestions | bool | `false` | suggest new pages after a dictation; the model gets every dictated text |
| languageModel.providers | string | `nil` | outside services that an administrator can add in Settings with only a key, each with `name`, `url` and `model`; `null` for the list that Athens comes with, which is Anthropic, Google and OpenAI, and `[]` for none. Nothing goes to one before it is added |
| languageModel.server.affinity | object | `{}` | affinity for scheduling |
| languageModel.server.contextSize | int | `8192` | how long a text and its answer can be together, in tokens, which are words or parts of words; more take more memory |
| languageModel.server.enabled | bool | `false` | run it, beside Athens; it downloads its model at each start of the pod |
| languageModel.server.extraEnv | list | `[]` | extra environment variables for the server |
| languageModel.server.image.pullPolicy | string | `"IfNotPresent"` | image pull policy |
| languageModel.server.image.repository | string | `"ghcr.io/ggml-org/llama.cpp"` | image repository |
| languageModel.server.image.tag | string | `"server-b13741"` | image tag |
| languageModel.server.modelUrl | string | `"https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/bc640142c66e1fdd12af0bd68f40445458f3869b/Qwen3-4B-Q4_K_M.gguf"` | address of a model in the GGUF format; the default has 2.5 GB |
| languageModel.server.nodeSelector | object | `{}` | node labels for scheduling |
| languageModel.server.podSecurityContext | object | `{"fsGroup":1000,"runAsGroup":1000,"runAsNonRoot":true,"runAsUser":1000,"seccompProfile":{"type":"RuntimeDefault"}}` | security context for the pod |
| languageModel.server.resources | object | `{"limits":{"memory":"5Gi"},"requests":{"cpu":"100m","memory":"4Gi"}}` | requests and limits |
| languageModel.server.runtimeClassName | string | `""` | runtime class of the pod, for example `nvidia` for a graphics card; the card also needs another image and a limit, see the README |
| languageModel.server.sleepAfterSeconds | int | `300` | idle time after which the model leaves the memory; the next text takes some seconds longer. -1 keeps it there |
| languageModel.server.threads | int | `4` | threads for the work; with fewer processor cores than this it gets much slower |
| languageModel.server.tolerations | list | `[]` | tolerations for scheduling |
| languageModel.textCleanup | bool | `true` | offer Clean up and Summarize; the model gets the texts that people use them on |
| languageModel.timeoutMs | int | `120000` | time that one text may take |
| languageModel.url | string | `""` | address, for example `https://api.openai.com/v1`; an outside service gets the texts of the jobs below that are on. They are all off when this is empty and `server.enabled` is false |
| livenessProbe | object | `{"httpGet":{"path":"/","port":"http"},"periodSeconds":15,"timeoutSeconds":5}` | checks Athens alone, so that a damaged store does not restart it over and over |
| mcp.enabled | bool | `false` | run the MCP server |
| mcp.image.pullPolicy | string | `"IfNotPresent"` | image pull policy |
| mcp.image.repository | string | `"ghcr.io/ww-daniel-mora/athens-mcp"` | image repository |
| mcp.image.tag | string | `""` | image tag; the chart's appVersion when empty |
| mcp.oauth.issuer | string | `""` | OpenID Connect provider that lets agents in; the `:issuer` of Athens |
| mcp.oauth.publicUrl | string | `""` | address of the MCP server for agents, for example `https://athens.example.com/mcp`; set it with `issuer`, and as `:resource` in the `:oidc` of Athens |
| mcp.resources | object | `{"limits":{"memory":"512Mi"},"requests":{"cpu":"50m","memory":"96Mi"}}` | requests and limits |
| mcp.service.port | int | `3020` | service and container port |
| metrics.enabled | bool | `false` | serve metrics |
| metrics.existingSecret | string | `""` | secret that holds a bearer token required for scraping; none when empty |
| metrics.port | int | `9091` | metrics port |
| metrics.serviceMonitor.enabled | bool | `false` | create a ServiceMonitor; needs the Prometheus Operator |
| metrics.serviceMonitor.interval | string | `"30s"` | scrape interval |
| metrics.serviceMonitor.labels | object | `{}` | labels that the Prometheus Operator selects on |
| metrics.tokenKey | string | `"token"` | key of the token in the secret |
| nameOverride | string | `""` | replaces the chart name in resource names |
| nodeSelector | object | `{}` | node labels for scheduling |
| opentelemetry.enabled | bool | `false` | send traces; metrics and logs have their own routes |
| opentelemetry.endpoint | string | `""` | OTLP over HTTP endpoint, for example `http://alloy.monitoring:4318` |
| opentelemetry.serviceName | string | `""` | service name in the traces; the full name when empty |
| persistence.accessModes | list | `["ReadWriteOnce"]` | access modes |
| persistence.annotations | object | `{}` | annotations for the claim |
| persistence.enabled | bool | `true` | keep data on a persistent volume |
| persistence.existingClaim | string | `""` | use this claim instead of creating one |
| persistence.size | string | `"10Gi"` | volume size |
| persistence.storageClassName | string | `""` | storage class; the cluster default when empty |
| podAnnotations | object | `{}` | annotations for the Athens pod |
| podLabels | object | `{}` | labels for the Athens pod |
| podSecurityContext | object | `{"fsGroup":1000,"fsGroupChangePolicy":"OnRootMismatch","runAsGroup":1000,"runAsNonRoot":true,"runAsUser":1000,"seccompProfile":{"type":"RuntimeDefault"}}` | security context for the Athens pod |
| readinessProbe | object | `{"httpGet":{"path":"/health-check","port":"http"},"periodSeconds":15,"timeoutSeconds":10}` | checks Athens and the stores it depends on |
| resources | object | `{"limits":{"memory":"3584Mi"},"requests":{"cpu":"250m","memory":"1Gi"}}` | requests and limits; the JVM heap is capped at 2560 MiB |
| securityContext | object | `{"allowPrivilegeEscalation":false,"capabilities":{"drop":["ALL"]},"readOnlyRootFilesystem":true}` | security context for the Athens container |
| service.port | int | `3010` | service and container port |
| service.type | string | `"ClusterIP"` | service type |
| serviceAccount.annotations | object | `{}` | annotations for the service account |
| serviceAccount.automount | bool | `false` | mount the API token; Athens does not use the Kubernetes API |
| serviceAccount.create | bool | `true` | create a service account |
| serviceAccount.name | string | `""` | name to use; generated from the full name when empty |
| smtp.address | string | `""` | server, for example `submissions://smtp.example.com:465` |
| smtp.enabled | bool | `false` | send invitations by mail |
| smtp.existingSecret | string | `""` | secret that holds the password |
| smtp.maxAttempts | int | `3` | attempts per message |
| smtp.passwordKey | string | `"password"` | key of the password in the secret |
| smtp.publicUrl | string | `""` | address of this installation, used in links |
| smtp.requireTls | bool | `true` | refuse to send without TLS |
| smtp.retryInitialMs | int | `250` | wait before the first retry |
| smtp.sender | string | `""` | sender of the messages |
| smtp.starttls | bool | `true` | upgrade the connection with STARTTLS |
| smtp.timeoutMs | int | `5000` | timeout per attempt |
| smtp.username | string | `""` | user name |
| startupProbe | object | `{"failureThreshold":120,"httpGet":{"path":"/","port":"http"},"periodSeconds":5}` | allows time to replay the graph before the other probes start |
| tolerations | list | `[]` | tolerations for scheduling |
| transcription.apiKeyKey | string | `"api-key"` | key of the key in the secret |
| transcription.existingSecret | string | `""` | secret that holds the key; none is sent when empty |
| transcription.model | string | `""` | name of the model; required with `url`, and else taken from the file name in `server.modelUrl` |
| transcription.server.affinity | object | `{}` | affinity for scheduling |
| transcription.server.enabled | bool | `false` | run it, beside Athens; it downloads its model at each start of the pod |
| transcription.server.extraEnv | list | `[]` | extra environment variables for the speech server |
| transcription.server.image.pullPolicy | string | `"IfNotPresent"` | image pull policy |
| transcription.server.image.repository | string | `"ghcr.io/ggml-org/whisper.cpp"` | image repository |
| transcription.server.image.tag | string | `"main-96ec4d9823e9d0211944172da35f9f29134af990"` | image tag |
| transcription.server.modelUrl | string | `"https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small-q8_0.bin"` | address of a Whisper model in the ggml format; larger ones hear better and take longer |
| transcription.server.nodeSelector | object | `{}` | node labels for scheduling |
| transcription.server.podSecurityContext | object | `{"fsGroup":1000,"runAsGroup":1000,"runAsNonRoot":true,"runAsUser":1000,"seccompProfile":{"type":"RuntimeDefault"}}` | security context for the pod |
| transcription.server.resources | object | `{"limits":{"memory":"1536Mi"},"requests":{"cpu":"100m","memory":"768Mi"}}` | requests and limits; a limit for the processor below `threads` makes it much slower |
| transcription.server.runtimeClassName | string | `""` | runtime class of the pod, for example `nvidia` for a graphics card; the card also needs another image and a limit, see https://ww-daniel-mora.github.io/athens/integration/speech/whisper-cpp-nvidia/ |
| transcription.server.speechDetectorUrl | string | `"https://huggingface.co/ggml-org/whisper-vad/resolve/9ffd54a1e1ee413ddf265af9913beaf518d1639b/ggml-silero-v5.1.2.bin"` | address of the model that finds where somebody speaks |
| transcription.server.threads | int | `4` | threads for the work; with fewer processor cores than this it gets much slower |
| transcription.server.tolerations | list | `[]` | tolerations for scheduling |
| transcription.timeoutMs | int | `300000` | time that the text of one recording may take |
| transcription.url | string | `""` | address, for example `https://api.openai.com/v1`; an outside service hears what people dictate. Dictation is off when this is empty and `server.enabled` is false |
| volumeMounts | list | `[]` | extra volume mounts for the Athens container |
| volumes | list | `[]` | extra volumes for the Athens pod |
