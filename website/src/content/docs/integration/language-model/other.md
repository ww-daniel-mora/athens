---
title: Another provider
description: What Athens requires of a language model service, and the addresses of more providers.
sidebar:
  label: Other providers
---

Athens works with a service that is compatible with OpenAI's Chat Completions API.

## Requirements

- The service answers `POST /chat/completions` under the address that you enter.
- It accepts the key as a bearer token, or needs no key.
- It answers `GET /models`, which Athens uses to show the state in **AI models**.
- For **Look further**, the model supports tools.

Athens sends `model` and `messages`, and for **Look further** also `tools` and `tool_choice`.

## More providers

In **Add provider**, choose **Other** and enter the address and a model:

| Provider | Address | Example of a model |
|---|---|---|
| [Mistral](https://docs.mistral.ai) | `https://api.mistral.ai/v1` | `mistral-small-latest` |
| [Groq](https://console.groq.com/docs/openai) | `https://api.groq.com/openai/v1` | `openai/gpt-oss-120b` |

These come from the documentation of the providers, and have not been tested.

## Reasoning models

A model that reasons before it answers can take longer than Athens waits. Turn the reasoning off in your service, choose a
faster model, or raise `languageModel.timeoutMs` in the Helm chart.

## See also

- [Connect a language model](/athens/integration/language-model/introduction/)
- [Server settings](/athens/configuration/server/)
