# Modernization learnings log

Companion to `DEPENDENCY_MODERNIZATION_PLAN.md`. One entry per phase, written
when the phase actually lands — what changed, what broke and the real root
cause (not just "reverted"), what was verified and how. Findings worth a
future session knowing before touching the same area again also get written
as a Serena project memory (`mcp__serena__write_memory`); this file is the
human-readable narrative, the memories are the structured/greppable index.

Started 2026-08-01, after diagnosing why the first modernization pass
(`MODERNIZATION_PLAN.md`) under-delivered against its own "inviolate"
dependency-currency goal — see `DEPENDENCY_MODERNIZATION_PLAN.md`'s Context
section for the full retrospective.
