---
title: Set up dictation
description: What dictation in Athens requires, and how to choose a speech service for it.
sidebar:
  label: Introduction
---

With dictation, people speak and Athens writes the text into a block. Athens sends each recording to a
speech service, which turns it into text. You choose the service, and dictation is off until you
configure one. Athens does not store recordings.

## Requirements

- **HTTPS.** Browsers allow a page to use the microphone only over HTTPS or on `localhost`. On any
  other address, Athens does not offer dictation.
- **A speech service.** You can run one in your cluster or use an external one.
- **Network access.** If your cluster blocks traffic by default, allow the connections in
  [Network policies](/athens/configuration/dictation/#network-policies).

## Choose a service

| Service | Who receives the recordings | What you need |
|---|---|---|
| [whisper.cpp on a CPU](/athens/integration/speech/whisper-cpp/) | Only your cluster | 4 CPU cores and 600 MB of memory |
| [whisper.cpp on an NVIDIA GPU](/athens/integration/speech/whisper-cpp-nvidia/) | Only your cluster | An NVIDIA GPU that is available to pods |
| [Groq](/athens/integration/speech/groq/) | Groq | An account and an API key |
| [OpenAI](/athens/integration/speech/openai/) | OpenAI | An account and an API key |
| [Another speech service](/athens/integration/speech/other/) | The operator of the service | A service that is compatible with OpenAI's API |

To try dictation, start with whisper.cpp on a CPU. It takes one setting and no account. For the most
accurate results in your own cluster, use a GPU, which makes the largest Whisper model practical.

## Dictate

Once a service is configured, dictate as follows:

1. Select the microphone at the top right, or press <kbd>Alt</kbd>+<kbd>M</kbd>. On a phone, tap
   **Dictate** at the bottom of the screen, or the microphone in the bar over the keyboard.
2. Allow the browser to use the microphone.
3. Speak for up to 5 minutes. The bars in the dictation bar move when Athens hears you.
4. Select **Done**, or use the button or keys from step 1 again.

The dictation bar shows where the text goes:

- If you are editing a block, the text goes to the cursor.
- Otherwise, the text goes into a new block at the end of the open page.
- If no page is open, such as in the graph view, the text goes into a new block in today's note.

If the service fails, the browser keeps the recording, and you can select **Try again**.

## See also

- [Dictation settings](/athens/configuration/dictation/)
- [Dictation troubleshooting](/athens/reference/dictation-troubleshooting/)
