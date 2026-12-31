# 33. Athens can read an LDAP directory

Date: 2026-12-30

## Status

Accepted. It adds a second way to
[ADR 32](0032-a-directory-can-say-who-has-an-account.md), which stays as it is.

## Context

Whoever runs several programs wants to manage people and groups in one place. With SCIM, the
directory has to call each program. Okta and Microsoft Entra do that. The directories that people
run themselves, such as LLDAP and OpenLDAP, do not: programs read them with LDAP. A program between
the two that turns LDAP into SCIM is one more thing to run.

OpenID Connect gives Athens the groups of someone only when they sign in. A new group is not known
to Athens at all until then.

## Decision

- Athens reads an LDAP directory every five minutes, as GitHub Enterprise Server and Confluence
  Data Center do. It is off until the configuration has the address of one.
- It knows LDAP and no product. The defaults are the attributes of the common schemas (RFC 2307 and
  RFC 4519) and `entryUUID` (RFC 4530). Filters say who counts.
- The protocol comes from a library, the
  [UnboundID LDAP SDK](https://github.com/pingidentity/ldapsdk) (Apache-2.0). `lib/ldap` is the only
  code that knows it.
- Both ways lead to the same accounts and groups, in `features/provisioning`. An installation has
  one directory: with SCIM and LDAP in the configuration, Athens does not start.
- LDAP does not sign anyone in. Athens never asks for a password of the directory. That stays with
  OpenID Connect, and the two meet by the verified email address.
- Everything is read each time, and compared. Someone who is not there any more is taken away, not
  deleted, because Athens cannot tell a person who left from a filter that is wrong.
- A directory that cannot be read completely changes nothing, and neither does one without people.
- The photo of a person comes along, from `jpegPhoto` (RFC 2798). Athens keeps a small copy with the
  account, made with [Thumbnailator](https://github.com/coobird/thumbnailator) (MIT) in `lib/photo`.
  A photo from a phone can hold the place where it was taken, and the copy has none of that. It is
  handed out only in graphs that the person is in, at an address that names its content, so a browser
  asks for it once.
- An administrator can take someone away in Athens, for when it cannot wait. That holds while the
  directory goes on having them.

## Consequences

A change counts after five minutes at most, also when someone leaves.

The whole directory is in memory for a moment. That suits some thousands of people.

Groups in groups are not followed, and Active Directory is not supported: it gives the id as
bytes, and the members of a large group in parts.
