# 24. The encryption key stays outside the cluster

Date: 2026-12-29

## Status

Accepted.

## Context

Athens keeps notes, files and accounts on volumes, readable for whoever gets a disk or a backup. A key
in a Kubernetes secret does not help against a stolen server: k3s, for example, keeps secrets
on the same disk, and so also the key that encrypts them.

Hosted services such as Slack, Atlassian and GitLab Dedicated keep the key in a separate key
service. With end-to-end encryption the server could not read the notes. Search, link suggestions and
agents need it to.

## Decision

- Everything that Athens keeps on its volumes is encrypted, or nothing is. Fluree encrypts the graph and the
  vectors by itself. Google's Tink encrypts files and the copy of the graph. A driver with
  SQLite3 Multiple Ciphers encrypts the accounts.
- The one key is 32 bytes that a person makes. Each part of Athens uses a key made from it.
- The key comes from a key service outside the cluster. The Secrets Store CSI Driver puts it in a
  file in memory. Athens knows no key service, only the file.
- There is no setting for a key in the cluster, and Athens does not take one from its
  configuration.
- An existing installation is encrypted at its next start. The old graph stays until somebody deletes it.

## Consequences

Encryption needs a second machine or a cloud. An installation on one machine can encrypt its disk
instead.

Whoever controls the running server can read the notes. Taking away the key works at the next
start.

A lost key is a lost graph. Fluree can change its key, but Athens cannot change that of files and
accounts.
