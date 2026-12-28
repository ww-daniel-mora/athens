# Dictation

Athens turns speech into text with a service that you choose. Each recipe here is a part of
the values for the [Helm chart](../helm/athens/README.md). Use one of them.

| Recipe | Who hears it | What it needs |
|---|---|---|
| [Your processor](#your-processor) | only you | 4 processor cores and 600 MB of memory while it works |
| [Your NVIDIA card](#your-nvidia-card) | only you | a card that Kubernetes can give to a pod |
| [Groq or OpenAI](#groq-openai-or-another-service) | the service | an account and a key |

A browser gives a page the microphone only over HTTPS, or on `localhost`.

## Your processor

The chart starts [whisper.cpp](https://github.com/ggml-org/whisper.cpp) beside Athens:

```yaml
transcription:
  server:
    enabled: true
```

On 4 cores, a recording of 8 seconds took 5 seconds. On a busy machine, one of 5 minutes took
nearly 3 minutes. With fewer cores than `transcription.server.threads` it gets much slower.

For another model, set `transcription.server.modelUrl` to the address of a file from
[this list](https://huggingface.co/ggerganov/whisper.cpp/tree/main). Larger ones hear better
and take longer.

## Your NVIDIA card

A card makes a larger model practical. The cluster needs the NVIDIA container toolkit and a
runtime class for it, which is often called `nvidia`. The driver decides which image fits.
`nvidia-smi` shows its version.

With driver 580 or later, and a card of the GTX 16 or RTX 20 series or later:

```yaml
transcription:
  server:
    enabled: true
    runtimeClassName: nvidia
    image:
      tag: main-cuda-96ec4d9823e9d0211944172da35f9f29134af990
    modelUrl: https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-large-v3.bin
    resources:
      limits:
        memory: 5Gi
        nvidia.com/gpu: 1
    # Only if the node of the card has this taint.
    tolerations:
      - key: nvidia.com/gpu
        operator: Exists
        effect: NoSchedule
```

With a driver from 535 to 575, take the last image that was built with CUDA 12, from August 2025.
It brings a library that hides the one of the driver, so tell it where to look:

```yaml
transcription:
  server:
    enabled: true
    runtimeClassName: nvidia
    image:
      tag: main-cuda-5527454cdb3e15d7e2b8a6e2afcb58cb61651fd2
    extraEnv:
      - name: LD_LIBRARY_PATH
        value: /usr/local/nvidia/lib:/usr/local/nvidia/lib64
    modelUrl: https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-large-v3.bin
    resources:
      limits:
        memory: 5Gi
        nvidia.com/gpu: 1
```

The image is a download of about 2 GB. Of the models, `ggml-large-v3.bin` hears best. It is a
download of 3.1 GB and takes about 4 GB of the card's memory. `ggml-large-v3-q5_0.bin` is the
same model, compressed: 1.1 GB, and about 2 GB on the card. If Helm waits for the pods, give it
enough time with `--timeout`.

Look into the log of the speech server after the first start. When it cannot use the card, it
says `no GPU found` and works on the processor, much slower:

```sh
kubectl --namespace athens logs deploy/athens-transcription | grep -i -e cuda -e gpu
```

### A card that other pods use

`nvidia.com/gpu` comes from NVIDIA's [device plugin](https://github.com/NVIDIA/k8s-device-plugin).
Each pod that asks for one takes a whole card, so when none is left, the speech server stays in
`Pending`. There are two ways out:

- [Time-slicing](https://github.com/NVIDIA/k8s-device-plugin#shared-access-to-gpus) makes several
  shares of one card.
- On a cluster with one node, leave out `nvidia.com/gpu`. The images ask the runtime class for
  all cards themselves. Kubernetes then doesn't count this pod.

Either way, all pods share the memory of the card, and nothing divides it. The speech server
holds its part all the time. Leave enough for the others: when the card is full, they fail.

## Groq, OpenAI or another service

The service hears all that people dictate. Put your key into a secret:

```sh
kubectl --namespace athens create secret generic athens-speech --from-literal=api-key="$KEY"
```

For [Groq](https://console.groq.com/docs/speech-to-text), which runs Whisper:

```yaml
transcription:
  url: https://api.groq.com/openai/v1
  model: whisper-large-v3-turbo
  existingSecret: athens-speech
```

For [OpenAI](https://developers.openai.com/api/docs/guides/speech-to-text):

```yaml
transcription:
  url: https://api.openai.com/v1
  model: gpt-transcribe
  existingSecret: athens-speech
```

Another service works when it takes the same requests as OpenAI's `/v1/audio/transcriptions`
and reads WebM and MP4, the formats that browsers record in. Give its address up to and with
`/v1`.

## Without the chart

Give Athens the same settings in `CONFIG_EDN`, and the key in `TRANSCRIPTION_API_KEY`:

```clojure
{:transcription {:url "https://api.groq.com/openai/v1" :model "whisper-large-v3-turbo"}}
```

## When it does not work

- **There is no `/Dictate` command.** Athens has no address of a service, or the page is not on
  HTTPS. Reload the page after you changed the settings.
- **"The speech service did not answer."** In a cluster that blocks traffic by default, let
  Athens reach port 8080 of the speech server, or port 443 of the outside service. The speech
  server itself has to reach huggingface.co over HTTPS when it starts.
- **"The speech service refused."** The key or the name of the model is wrong. The log of
  Athens has the status that the service gave.
