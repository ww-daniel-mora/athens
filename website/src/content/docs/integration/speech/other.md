---
title: Another speech service
description: Connect Athens to any speech service that is compatible with OpenAI's transcription API.
sidebar:
  label: Another service
---

Athens works with any speech service that is compatible with OpenAI's transcription API. The service
can run in your own network or be an external one.

## Requirements

The service must:

- accept requests at `/audio/transcriptions`, below the address that you configure
- accept recordings in WebM and MP4, the formats that browsers record in
- respond with JSON that contains the transcribed text in the field `text`
- accept its API key as a bearer token, if it requires a key

## Configuration

1. If the service requires an API key, store it in a secret. Replace `$KEY` with your key, or set the
   shell variable `KEY` first:

   ```sh
   kubectl --namespace athens create secret generic athens-speech --from-literal=api-key="$KEY"
   ```

2. Set the address of the API, up to and including `/v1`, the model, and the name of the secret. Leave
   out `existingSecret` if the service requires no key:

   ```yaml title="values.yaml"
   transcription:
     url: http://speech.example.com:8000/v1
     model: the-name-of-the-model
     existingSecret: athens-speech
   ```

3. [Upgrade the release](/athens/get-started/kubernetes/#change-the-configuration) with this file.

4. Reload Athens, type `/Dictate` in a block, and
   [dictate a sentence](/athens/integration/speech/introduction/#dictate). The text appears in the
   block.

## See also

- [Speech to text in the OpenAI documentation](https://developers.openai.com/api/docs/guides/speech-to-text)
- [Dictation settings](/athens/configuration/dictation/)
- [Dictation troubleshooting](/athens/reference/dictation-troubleshooting/)
