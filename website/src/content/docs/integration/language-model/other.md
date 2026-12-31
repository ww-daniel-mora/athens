---
title: Another provider
description: What Athens requires of a language model service, and the addresses of more providers.
sidebar:
  label: Other providers
---

Athens works with a service that is compatible with OpenAI's Chat Completions API.

## Requirements

- `POST /chat/completions`, below the address that you enter, answers with text.
- The service takes the key as a bearer token, or needs no key.
- For **Look further**, the model supports tools.
- For the state in **AI models**, `GET /models` answers.

Athens sends `model` and `messages`, and for **Look further** also `tools` and `tool_choice`.

## More providers

In **Add provider**, choose **Other** and enter the address and a model:

| Provider | Address | Example of a model |
|---|---|---|
| [Mistral](https://docs.mistral.ai) | `https://api.mistral.ai/v1` | `mistral-small-latest` |
| [Groq](https://console.groq.com/docs/openai) | `https://api.groq.com/openai/v1` | `openai/gpt-oss-120b` |

The addresses and models come from the documentation of the providers. They have not been tested with accounts.

## Models that think first

A model that thinks before it answers can take longer than Athens waits. Turn the thinking off in your service, choose a faster
model, or raise `languageModel.timeoutMs` in the Helm chart.

## See also

- [Connect a language model](/athens/integration/language-model/introduction/)
- [Server settings](/athens/configuration/server/)
