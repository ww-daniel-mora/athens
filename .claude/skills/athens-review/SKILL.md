---
name: athens-review
description: Repository-specific code review for Athens that runs deterministic checks first and leaves judgement for what tools cannot see. Use when reviewing a change, a branch or the Helm chart in this repository.
---

# Athens review

Run the scripts, report what they print, then do the judgement pass. Do not
describe what a tool would say; run it. There are no baseline or allowlist
files: a finding is fixed, not recorded.

## Helm chart (`helm/athens`)

Run `scripts/review-helm.sh`, then follow `references/helm.md`.

## Every bug found

Answer the questions in `references/bug-design-questions.md` for each
confirmed bug, and report the design cause beside the bug.

## Application code

Not yet in this skill. The design, tooling and security checks are being
moved in from review prototypes; until they land, the only scripted checks
here are for the Helm chart.
