# Blockout repository guidance

- Start with the [contribution guide](CONTRIBUTING.md), [local setup](README.md#local-development) and [specifications](README.md#specifications).
- Follow the [constitution](.specify/memory/constitution.md) for every change. Apply [KISS, DRY and YAGNI](.specify/memory/constitution.md#v-proportionate-simplicity) during planning, implementation and review, including refactors.
- For changes to intended behavior, follow the [Spec Kit workflow](.specify/memory/constitution.md#spec-kit-integration) installed in this repository. Keep official imports intact.
- Keep requirements in the owning specification and update affected plans, tasks and contracts. Use the [code conventions](README.md#code-readability).

## Development

- Keep personal data, private diagnostics, access credentials and provider payloads outside public artifacts. Use synthetic or non-sensitive public data for examples and tests.
- Use local services for development. Maintainers coordinate access to hosted environments, private design sources and provider accounts.
- Follow the [schema lifecycle](specs/003-shared-quality/plan.md#runtime-data-and-consistency) for changes to PostgreSQL.

## Git delivery

- Use [English for GitHub contributions](CONTRIBUTING.md).
- Follow the [pull request](CONTRIBUTING.md#open-your-first-pull-request) and [maintenance branch](MAINTAINING.md#patch-production-and-bring-the-fix-back-to-main) workflows.

## Verification

- Run the [applicable checks](README.md#verification) and report execution limits. Use the actual native or provider boundary for claims that depend on it.
- Follow the [accessibility qualification scope](specs/003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity).
