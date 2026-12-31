---
title: Dictation troubleshooting
description: Causes and solutions of common problems with dictation in Athens.
---

The *speech server* is whisper.cpp, which the Helm chart runs when `transcription.server.enabled` is `true`.

## Check the connection

Under **Settings > Server > AI models**, administrators see the state of **Dictation**:

- **Answers:** Athens reaches the speech service. The check sends no recording, so transcribing can still fail.
- **Does not answer:** see
  ["The speech service did not answer"](#the-speech-service-did-not-answer).
- **Refuses the key:** the API key is wrong or missing.
- **Off:** no speech service is configured.

A speech service that fails doesn't affect `/health-check`.

## The microphone button is missing

Check the following, in this order:

1. The address of the page starts with `https://`, or its host is `localhost`. Browsers don't let
   other pages use the microphone.
2. A speech service is configured, in **Settings > Server > AI models** or in the Helm chart.
3. You reloaded the page after the configuration changed.

## "The speech service did not answer"

Athens can't reach the speech service, or the service is overloaded, has an error, or takes longer than
[`timeoutMs`](/athens/configuration/dictation/#timeoutms). An external service can also have a rate limit that you
exceeded.

- If you use the speech server, check that its pod is running:

  ```sh
  kubectl --namespace athens get pods --selector app.kubernetes.io/name=athens-transcription
  ```

  If it isn't, see [The speech server does not start](#the-speech-server-does-not-start).

- If your cluster blocks traffic by default, check the
  [network policies](/athens/configuration/dictation/#network-policies).
- If the service returned an error, the log of Athens contains the HTTP status:

  ```sh
  kubectl --namespace athens logs deploy/athens
  ```

## "The speech service refused"

The API key, the model name, or the address is probably wrong. The log of Athens contains the HTTP status that the service
returned:

```sh
kubectl --namespace athens logs deploy/athens
```

## "The speech service is busy"

Athens sends at most two recordings to the service at the same time. Try again in a moment.

## "No sound yet"

Athens is recording, but hears nothing. Check that the microphone isn't muted, and that the browser uses the right one.

## "Athens may not use the microphone"

The browser blocks the microphone for this site. Allow it in the site settings of the browser, and
start again.

## "No microphone"

The browser found no microphone. Connect one, and check that the operating system lets the browser use it.

## "Nothing was heard"

The service found no speech in the recording. Check that the browser uses the right microphone and that
it's on, and start again.

## The speech server does not start

The status of the pod shows the cause:

```sh
kubectl --namespace athens get pods --selector app.kubernetes.io/name=athens-transcription
```

- **`Pending`:** no node can run the pod, for example because none has enough free memory or a free
  `nvidia.com/gpu`. The events at the end of this output contain the reason:

  ```sh
  kubectl --namespace athens describe pods --selector app.kubernetes.io/name=athens-transcription
  ```

  To use a GPU that other pods use, see
  [Share the GPU](/athens/integration/speech/whisper-cpp-nvidia/#share-the-gpu).
- **`Init`:** the pod is downloading its models. If the download fails, the log shows the reason:

  ```sh
  kubectl --namespace athens logs deploy/athens-transcription --container models
  ```

## Transcription is slow

- On a CPU, check that the speech server has at least as many CPU cores as
  [`server.threads`](/athens/configuration/dictation/#serverthreads).
- On a GPU, look for `using CUDA0 backend` in the log of the speech server:

  ```sh
  kubectl --namespace athens logs deploy/athens-transcription | grep -i cuda
  ```

  If the line is missing, the speech server runs on the CPU. The line `no GPU found` can also appear when
  the GPU is used, because the part that detects speech always runs on the CPU.

## Failed to initialize CUDA

The log of the speech server contains this line, and the server runs on the CPU:

```text
failed to initialize CUDA: forward compatibility was attempted on non supported HW
```

The speech server loaded the CUDA driver library of its image instead of the one from your driver.
Set `LD_PRELOAD` to the library of your driver, with the version that `nvidia-smi` shows:

```yaml title="values.yaml"
transcription:
  server:
    extraEnv:
      - name: LD_PRELOAD
        value: /usr/lib/x86_64-linux-gnu/libcuda.so.535.247.01
```

If `LD_PRELOAD` is already set, check that its version matches the driver.

## The speech server restarts on every recording

Dictation fails, and the pod of the speech server restarts each time. Its last state shows exit code 139:

```sh
kubectl --namespace athens describe pods --selector app.kubernetes.io/name=athens-transcription
```

This happens when the image for driver 535 to 575 runs with driver 580. The image contains older driver
libraries, which don't work with the new driver. Use the
[configuration for driver 580 or later](/athens/integration/speech/whisper-cpp-nvidia/#configuration), and
remove `LD_PRELOAD`.

## Couldn't look for new pages

The language model didn't answer when Athens asked it for [new pages](/athens/integration/speech/introduction/#suggest-new-pages).
The dictated text is still in its block.

If the Helm chart runs the model, check that its pod is running, and that Athens can reach it:

```sh
kubectl --namespace athens get pods --selector app.kubernetes.io/name=athens-language-model
kubectl --namespace athens exec deploy/athens -- curl --silent http://athens-language-model:8080/health
```

If only the second command fails, check that no network policy blocks Athens from port 8080 of the pod
`athens-language-model`.
