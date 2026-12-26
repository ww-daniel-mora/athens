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

## Text

Run `npm run -s docs && npm run -s lint:docs`. Then read every changed docstring,
comment, and document against the `athens-docs` skill. History and plans in them
are findings.

## Application code

1. Run `npx --yes yarn@1.22.22 -s lint`. It includes `scripts/check-bricks.mjs`, which fails when a
   brick is entered other than by its front door, or promises something its
   contract test does not cover.
2. Run `node .claude/skills/athens-review/scripts/measure-design.mjs` and follow `references/bricks.md`.
   When `.github` changed, run `actionlint`.
   Every design finding names the number, or the failed question, behind it.

A new or changed brick is also reviewed with `references/review-a-brick.md`.
The skill `athens-brick` says how one is made.

Security checks are not in this skill yet.
