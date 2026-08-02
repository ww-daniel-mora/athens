# Athens behavior harness

The harness treats `behavior/upstream-ref` as an executable behavior oracle.
It never takes the current branch's output as the expected result. Shared
scenarios execute against both builds, canonical graph snapshots are compared,
and differences must be listed in `divergences.json` with a project decision as
their authority.

Use `scripts/behavior-harness.sh quick` while developing and
`scripts/behavior-harness.sh full` before completing a modernization phase.
The full command builds two isolated images from source archives, uses temporary
containers and data, and writes reports under `target/behavior/`. It never uses
the repository's `docker-compose.yml` or `athens-data/` volume.

`quick` validates the current implementation only. `differential` accepts two
already-running URLs, which is useful while developing the scenario library:

```sh
scripts/behavior-harness.sh differential http://localhost:3001 http://localhost:3002
```

The differential run is intentionally layered:

- canonical DataScript snapshots compare shared graph behavior with the pinned
  oracle after editing, indentation, undo, and redo;
- rendered DOM contracts compare page-link, hashtag, anchor alignment, and
  viewport layout behavior;
- navigation exercises sidebar state, theme restoration, Settings, All Pages,
  Graph, and Daily Notes;
- current-only contracts exercise bootstrap/login/logout, invitations, role
  changes, revocation, health, metrics, session isolation, two-client delivery,
  and disconnect/reconnect catch-up;
- the full command also runs the repository backend and Playwright suites before
  starting either differential container.

The core-editing screenshot is a gate, not merely a diagnostic: ImageMagick
must be installed, dimensions must match, and changed pixels (after the
manifest's fuzz allowance) must remain below the reviewed threshold. Reports,
source screenshots, and the visual diff are written under
`target/behavior/differential/`.

OIDC provider profile/PKCE and issuer-subject account-binding guarantees are
covered by focused backend tests. The harness does not pretend to contact a
real identity provider. Likewise, the full command proves that disposable
current/oracle containers boot, but it does not exercise Helm or the separately
approved Fluree deployment cutover.
