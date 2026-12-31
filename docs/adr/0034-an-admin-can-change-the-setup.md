# 34. An admin can change parts of the setup in Athens

Date: 2026-12-31

## Status

Accepted.

## Context

The configuration of the server decided which AI services and which mail server Athens uses. To change one
took access to the machine or the chart, and a restart. Administrators expect to do it in Settings.

## Decision

- An administrator can change the language model, dictation and email in Settings. A change is kept in the
  account store and wins over the configuration, setting by setting. Taking it back gives the configured
  value. Grafana and Open WebUI put a saved setting over the configured one too.
- A change counts at once. Each request looks up what is in force, and the client of an AI service is made
  again only when its settings changed.
- The API shows whether there is a key or a password, never what it is.
- A key, a username and a password belong to one address. A new address takes them away, and a configured
  key is never sent to an address that an administrator typed. Otherwise an administrator could read the
  secrets of the machine by naming their own server.
- The rest stays with the configuration. A wrong sign-in provider locks everyone out, and another address for
  notes or files shows an empty graph. Another model for the search by meaning has to read every block again.

## Consequences

An administrator can make the server connect to any address that its network allows, and send the texts of
everyone there. Whoever does not want that limits the network of the server.

Keys and passwords that are typed in Athens are in the file of the account store. It is encrypted only when
encryption is on.

A change in the chart does nothing for a setting that was changed in Athens. The arrow beside the setting
shows that.
