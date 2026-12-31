# 36. Athens keeps several providers of a model, and uses one

Date: 2026-12-31

## Status

Accepted. Adds to [34](0034-an-admin-can-change-the-setup.md).

## Context

An administrator could change the address, the model and the key of the language model. Trying another provider meant
that the key of the first was gone, and going back meant typing everything again. The administrator also had to know the address.

## Decision

- An administrator can add providers for the language model and for dictation. Each has its own name, address, model
  and key. One is in use, for everyone.
- The configured service is always one of them, as "Server default". It keeps the changes and the arrows of decision 34, and
  can't be removed.
- Removing the provider in use goes back to the configured service.
- Athens comes with a short list of providers to choose from: a name, an address and a model that is cheap and current. The
  chart can replace the list. The list is a help for typing, not a limit: any address can be entered.
- Athens speaks one API, the Chat Completions of OpenAI, and has no code for a certain provider. When a service refuses
  a question with tools with the status 400, Athens asks again in the forms that newer models want: without reasoning, and
  without demanding a tool.

## Consequences

The models in the list get old. Whoever changes the list checks them in the documentation of the provider.

A provider that only offers another API needs a gateway, such as OpenRouter.

A refused question with tools can take up to three requests.
