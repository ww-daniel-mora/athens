---
title: Dictation troubleshooting
description: Causes and solutions of common problems with dictation in Athens.
---

Headings in quotation marks are messages that Athens shows. The *speech server* is whisper.cpp, which
the Helm chart runs when `transcription.server.enabled` is `true`.

## Check the connection

The **Instance** card in **Settings** shows an administrator whether each service answers Athens:

- **Dictation answers:** Athens reaches the speech service. The check sends no recording, so the service
  can still fail to transcribe one.
- **Dictation does not answer:** see
  ["The speech service did not answer"](#the-speech-service-did-not-answer).
- **Dictation refuses the key:** the API key is wrong or missing.
- **Dictation off:** no speech service is configured.

The card shows the same for the language model and the search by meaning. None of them affects
`/health-check`, because the rest of Athens works without them.

## The microphone button is missing

Check the following, in this order:

1. The address of the page starts with `https://`, or its host is `localhost`. Browsers do not allow
   other pages to use the microphone.
2. A speech service is configured: `transcription.url` or `transcription.server.enabled` is set.
3. You have reloaded the page since the configuration changed.

## "The speech service did not answer"

Athens cannot reach the speech service, or the service is overloaded, has an error, or takes longer than
[`timeoutMs`](/athens/configuration/dictation/#timeoutms). An external service also causes this message
when you exceed its rate limit.

- If you use the speech server, check that its pod is running:

  ```sh
  kubectl --namespace athens get pods --selector app.kubernetes.io/name=athens-transcription
  ```

  If it is not, see [The speech server does not start](#the-speech-server-does-not-start).

- If your cluster blocks traffic by default, check the
  [network policies](/athens/configuration/dictation/#network-policies).
- If the service returned an error, the log of Athens contains the HTTP status:

  ```sh
  kubectl --namespace athens logs deploy/athens
  ```

## "The speech service refused"

The service rejected the request. The usual causes are a wrong API key, model name, or address. The log of Athens contains the HTTP status that the
service returned:

```sh
kubectl --namespace athens logs deploy/athens
```

## "The speech service is busy"

Athens sends at most two recordings to the service at the same time. Wait a moment, then try again.

## "No sound yet"

Athens is recording, but the microphone gives no sound. Check that the microphone is not muted, and that
the browser uses the right one.

## "Athens may not use the microphone"

The browser blocks the microphone for this site. Allow it in the browser's settings for the site, then
start again.

## "No microphone"

The browser found no microphone that it can use. Connect one, and check that the operating system lets
the browser use it.

## "Nothing was heard"

The service found no speech in the recording. Check that the browser uses the right microphone and that
it is on, then start again.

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
libraries, which do not work with the new driver. Use the
[configuration for driver 580 or later](/athens/integration/speech/whisper-cpp-nvidia/#configuration), and
remove `LD_PRELOAD`.

## Couldn't look for new pages

After a dictation, Athens asks the language model which names could become new pages. This message appears
when the language model does not answer. The dictated text is still in its block.

Check that its pod runs, and that the pod of Athens can reach it:

```sh
kubectl --namespace athens get pods --selector app.kubernetes.io/name=athens-language-model
kubectl --namespace athens exec deploy/athens -- curl --silent http://athens-language-model:8080/health
```

If only the second command fails, look for a network policy that limits the pod of Athens. It has to allow
port 8080 of the pod `athens-language-model`.
