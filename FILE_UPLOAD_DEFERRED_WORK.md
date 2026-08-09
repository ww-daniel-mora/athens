# File Upload: Deferred Work & Research Notes

## Context

This document captures what didn't make it into the initial file/blob
upload implementation (`self_hosted.web.assets`, the `:asset/create` op,
`![alt](url)`/`[filename](url)` rendering, and the pluggable
disk/S3 `AssetStore`), plus the research this session's design was built
on - so a future plan can pick any of this up without re-deriving it.

## Deferred scope

- **Drag-and-drop onto the editor.** Paste (`:paste-image`) and the
  Attachment slash command already cover "get a file in" for v1; a
  dedicated drop-target listener on the editor textarea/contenteditable
  is a real, separate UI surface.
- **A richer "attachment card" component.** Non-image files currently
  render as a plain `[filename](/api/assets/hash)` link (reusing the
  already-working `link`/`md-link` grammar, `parser/impl.cljc:99,102-113`
  and `parse_renderer.cljs:250-259` - zero new parser/renderer code).
  A filename/size/download-icon card would reuse the `:header/url`
  "URL-stored-as-a-block-property, rendered by a small bespoke component"
  idiom already established by Cover Photo
  (`node_page.cljs:520-542`, `Page.tsx`'s `PageHeaderImage`).
- **PDF inline preview/annotation.** Needs a real frontend dependency
  (e.g. pdf.js) - well beyond "store and link to a file."
- **Image thumbnailing/resizing on upload.** Needs a JVM image-processing
  library and real EXIF-orientation handling. Serving the original
  resolution today matches the pre-fork Welcome-page precedent
  (`athens_datoms.cljc`'s hardcoded S3 GIF), not a regression.
- **Storage garbage collection.** An asset whose only referencing block is
  later edited away becomes unreferenced but is never deleted from disk/
  bucket or DataScript. GC would need a reference-scan across
  `:block/string` content for `](...hash...)` occurrences - disk/bucket
  usage grows monotonically until this exists.
- **Per-user storage quotas.** Only a flat max-upload-bytes-per-request
  cap exists (`web/assets.clj`'s `default-max-upload-bytes`, 25MB
  default); no `:asset/uploader`-scoped byte-sum enforcement.
- **Presigned direct-to-`S3AssetStore` uploads/downloads.** v1 always
  proxies bytes through the JVM app for both backends - simpler and
  uniform, and presigning is a real optimization only worth adding once
  proxying is an actual bottleneck.
- **Automating Garage's cluster-layout bootstrap** turned out to be
  unnecessary, not deferred - see the Garage research below.
- **Profile pictures and Gravatar** - the original trigger for this
  whole investigation. This must be replanned against the current ownership
  split: profile state belongs in SecureStore, while the uploaded asset remains
  collaborative graph content identified by its hash. There is no graph user
  entity on which to store an asset reference.

## Research notes

### Upstream (`athens/athens` on GitHub) findings

- **`upstream/minio-doc`** (one commit, `doc/minio.md`) turned out to be
  unrelated to asset storage - it's notes on standing up a local MinIO/S3
  server to test **Electron's auto-updater** (electron-builder's own
  S3-based update feed), a dead end for this purpose, not reused.
- **`upstream/page-header`** (the original, never-merged Cover Photo
  attempt) has a real find: `src/cljs/athens/electron/images.cljs`'s
  `save-image`, the original Electron-era image-paste handler. It wrote
  pasted images straight to the local Electron filesystem
  (`fs.writeFileSync`) and spliced `![](file://...)` into the block, and
  carries this unresolved comment from when the team went dark:
  > `;; TODO: this functionality needs to create an event instead and
  > upload the file to work with RTC.`

  That's the original team independently reaching the same conclusion
  this implementation reaches (a real upload+event is required once
  there's more than one client) - it was never built. It also explains
  why today's (now-fixed) `:paste-image` stub had the odd `head`/`tail`
  argument shape it did: a vestige of this exact original function's
  signature, carried through the Electron-removal refactor.
- The Welcome page's hardcoded
  `![](https://athens-assets-1.s3.us-east-2.amazonaws.com/welcome.gif)`
  (`athens_datoms.cljc`) is further proof pre-fork Athens actually
  uploaded to a real S3 bucket - historical precedent for both the
  `![alt](url)` rendering target and for S3-compatible storage generally.

### MinIO vs. Garage vs. SeaweedFS

- **MinIO Community Edition was archived in February 2026** - no more
  security patches, no pre-built OSS binaries. Excluded from the
  `AssetStore` backend list for this reason, even though it's the most
  commonly-known name in this space.
- **Garage** and **SeaweedFS** are its live successors. Garage was chosen
  for the first (and, for now, only) S3-compatible implementation:
  lighter-weight, built specifically for small self-hosted setups,
  matching Athens's own deployment scale. SeaweedFS's extra POSIX/WebDAV/
  erasure-coding surface is real but unneeded here - worth reconsidering
  if a future need (e.g. very large deployments, erasure coding) actually
  calls for it.

### Garage deployment specifics (Helm)

- Garage does **not** publish an installable Helm chart repository or OCI
  reference - its chart only exists inside its own git repo
  (`git.deuxfleurs.fr/Deuxfleurs/garage`), installable by cloning and
  pointing `helm install`/`helm dependency` at a local path. This ruled
  out a clean `Chart.yaml` `dependencies:` entry; `helm/athens/templates/
  garage.yaml` hand-writes Garage's manifests directly instead (Secret x2,
  PVC, Deployment, Service), the same way `deployment-fluree.yaml`
  already hand-writes Fluree's.
- **Garage v2.3.0+'s `garage server --single-node --default-bucket
  --default-access-key` flags fully auto-bootstrap a single-node cluster**
  (layout assignment, bucket creation, access-key creation, all from env
  vars: `GARAGE_DEFAULT_BUCKET`/`GARAGE_DEFAULT_ACCESS_KEY`/
  `GARAGE_DEFAULT_SECRET_KEY`) - idempotent on every container start, not
  just first install. This is why the shipped implementation needs **no**
  separate Helm hook Job for cluster-layout bootstrapping (an earlier
  version of this plan assumed one would be needed) - "just works" on
  `helm install` with `garage.enabled: true` alone.
- Container image: `dxflrs/garage` on Docker Hub, pinned to `v2.3.0`.
- `garage.toml` still requires real secret values even in single-node
  mode (`rpc_secret`, `admin_token`, `metrics_token`) - generated once and
  kept stable across `helm upgrade` via the standard Helm
  lookup-existing-Secret-first idiom (`helm/athens/templates/garage.yaml`).

### `com.cognitect.aws/api` against non-AWS S3-compatible endpoints

- Confirmed working pattern: `(aws/client {:api :s3 :endpoint-override
  {:protocol :http :hostname "..." :port ...}})` - the standard way
  Clojure code talks to MinIO/Garage-style targets.
- A `:region` value is still required even though it's meaningless to
  Garage - not a workaround, Garage's own `garage.toml` requires *some*
  region string on its side too (`s3_region`, defaults to `"garage"`
  throughout this implementation).
- Real coordinates used (verified against the library's own README,
  since it isn't on Clojars, only Maven Central):
  `com.cognitect.aws/api 0.8.838`, `com.cognitect.aws/endpoints
  871.2.50.3`, `com.cognitect.aws/s3 871.2.49.4`.

### Historical finding from the former graph-identity model

> This section records why the identity-surface guard was introduced. Its
> `:user/*` and `:api-token/*` graph operations were subsequently deleted by
> the full SecureStore split and are not current implementation guidance. See
> `docs/AUTH_DESIGN.md` for the active model.

While designing `:asset/create`'s resolver, `:api-token/create`'s own
resolver (`resolver/atomic.cljc`) was found to trust `:api-token/user`
directly from client-supplied `op/args` rather than deriving it from the
event's own server-stamped `:event/user` - and `:api-token/create` is
reachable via the generic `POST /api/v1/ops` surface
(`graph_api.clj`'s `submit-op!`, gated only by role, defaulting unlisted
types like this one to `:member`). A `:member`-role Bearer token holder
could submit a raw `:api-token/create` op naming a *different* user's uid
with a token hash of a value they themselves generated, forging a usable
credential for that other account.

`git log` confirms this is the third time this exact bug shape (a
client-suppliable identity claim trusted somewhere in the write path
instead of derived from the authenticated session/token) has had to be
found and closed: `79d5a511`'s WS `:presence/update` identity-forgery fix
(a blind `merge` let a client rewrite its own session's `:user/uid`) and
the `exec!`/`authorized?` unification in the same commit were the first
two. This was the third - and once found, a systematic scan of every
other atomic op's `op/args` schema turned up a **fourth**:
`:user/invite`'s `:user/invited-by` (lower severity - misattribution of
who sent an invite, not credential forgery, but the identical shape).

Both are now fixed the same way `:asset/create` was designed from the
start: no identity-claiming field in `op/args` at all - the resolver
derives it via `resolver.atomic/authenticated-sender` (or
`authenticated-sender-or-nil` for `:user/invite`'s one legitimately-
unauthenticated case, the bootstrap admin), a single named, greppable
choke point. `web/tokens.clj`'s `create-handler` and `web/admin.clj`'s
`invite-handler` now stamp the session's own uid via
`common-events/add-user-uid` before submitting, matching every other
server-constructed event.

**Going forward**: `src/clj/athens/self_hosted/identity_surface.clj` +
`IDENTITY_SURFACE.edn` (repo root) make this class of gap deterministically
checkable rather than something that has to be independently rediscovered
a fifth time. The scanner walks `common-events.graph.schema/atomic-op`'s
own malli registry - the actual schema `POST /api/v1/ops` and the WS
protocol validate against, not a re-derived guess - flags every
identity-shaped `op/args` field (a broad, deliberately over-inclusive
name-pattern match: `uid`/`user`/`assign`/`author`/`owner`/`invited`/
`upload`/`sender`/`creator`), and cross-checks the result against the
checked-in registry, wired into the normal JVM suite
(`identity_surface_test.clj`) the same way `AUTH_SURFACE.edn`/
`auth_surface_test.clj` already gate route authentication. A new
identity-shaped field added to any op's schema without a matching,
reviewed `IDENTITY_SURFACE.edn` entry now fails the build - the review
step forces the same "is this genuinely naming a third party, or is it
secretly a self-attribution claim in disguise" judgment call by hand,
every time, rather than relying on it being caught by chance during an
unrelated feature's design review (which is how instances two through
four were actually found).
