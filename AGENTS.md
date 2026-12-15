# Blockout repository guidance

Start with the [contribution guide](CONTRIBUTING.md), [local setup](README.md#local-development) and [owning specification](README.md#specifications).

Use the [skills](.agents/skills/) relevant to the task. Blockout's constitution, specifications, plans and contracts take precedence over general skill guidance. Preserve the rules for [private erasure diagnostics](specs/004-advertising-privacy-legal/spec.md#purposes-minimization-and-shared-restrictions) and [announcement image transactions](specs/015-in-app-announcements/data-model.md#consistency-and-files).

## Development

- Follow the [constitution](.specify/memory/constitution.md) for every change, including refactors.
- For changes to intended behavior, use the installed Spec Kit workflow. Keep official imports intact.
- Update affected specifications, plans, tasks and contracts. Follow the [code conventions](README.md#code-readability).
- Keep personal data, private diagnostics, access credentials and provider payloads outside public artifacts. Use synthetic or non-sensitive public data for examples and tests.
- Use local services for development. Maintainers coordinate access to hosted environments, private design sources and provider accounts. Keep detailed [design review evidence](.specify/memory/constitution.md#iii-design-review) with its private source.
- Follow the [schema lifecycle](specs/003-shared-quality/plan.md#runtime-data-and-consistency) for changes to PostgreSQL.

## Git delivery

Use English for GitHub contributions and commit messages. Follow the [pull request](CONTRIBUTING.md#open-your-first-pull-request) and [maintenance branch](MAINTAINING.md#patch-production-and-bring-the-fix-back-to-main) workflows.

## Verification

- Run the [applicable checks](README.md#verification) and report execution limits. Use the actual native or provider boundary for claims that depend on it.
- Follow the [accessibility qualification scope](specs/003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity).
