---
title: A model in your cluster
description: Let the Helm chart of Athens run a language model in your own cluster.
---

The Helm chart can run a language model beside Athens. Your notes stay in your cluster, and you don't need an account or a key.

## Configuration

Turn on the server for the model, then [upgrade the release](/athens/get-started/kubernetes/#change-the-configuration):

```yaml title="values.yaml"
languageModel:
  server:
    enabled: true
```

The chart starts [llama.cpp](https://github.com/ggml-org/llama.cpp) with Qwen3, a model with 4 billion parameters. It needs about 4 GB of
memory. On 4 CPU cores, it takes seconds to clean up a text, and much longer to answer a question.

For another model, or for an NVIDIA GPU, see
[Language model in the README of the chart](https://github.com/ww-daniel-mora/athens/blob/main/helm/athens/README.md#language-model).

## Use it beside other providers

In Athens, this model is **Server default** under **Settings > Server > AI models**. When you
[add a provider](/athens/integration/language-model/introduction/#add-a-provider), you can go back to this model at any time.

## Limits

- Small models lose details. Check what **Clean up** and **Summarize** write. Undo brings the old text back.
- After 5 minutes without a request, the model leaves the memory. The next request takes some seconds longer.

## See also

- [Connect a language model](/athens/integration/language-model/introduction/)
