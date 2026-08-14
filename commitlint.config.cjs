// Enforces conventional-commit messages for new commits going forward -
// does not reconcile or rewrite the project's own commit history, which
// predates this being enforced. Extends the standard 11 types
// (@commitlint/config-conventional) with two of this project's own
// pre-existing additions from package.json's standard-version config:
// "enhance" (a change bigger than a fix but not a new feature) and "wip"
// (checkpoint commits on in-progress work). Scope is intentionally left
// unrestricted (no scope-enum) - this repo already uses free-form scopes
// like (api), (chakra), (deploy), (auth) rather than a fixed list.
module.exports = {
  extends: ['@commitlint/config-conventional'],
  rules: {
    'type-enum': [
      2,
      'always',
      [
        'build',
        'chore',
        'ci',
        'docs',
        'enhance',
        'feat',
        'fix',
        'perf',
        'refactor',
        'revert',
        'style',
        'test',
        'wip',
      ],
    ],
  },
};
