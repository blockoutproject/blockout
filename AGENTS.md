# Blockout repository guidance

- Start with the [contribution guide](CONTRIBUTING.md), [local setup](README.md#local-development) and [specifications](README.md#specifications).
- For a change to intended behavior, follow the [constitution](.specify/memory/constitution.md) and the version of Spec Kit installed in this repository. Keep official imports intact.
- Keep requirements in the owning specification and update affected plans, tasks and contracts. Use the [code conventions](README.md#code-readability).

## Development

- Keep personal data, private diagnostics, access credentials and provider payloads outside public artifacts. Use synthetic or non-sensitive public data for examples and tests.
- Use local services for development. Maintainers coordinate access to hosted environments, private design sources and provider accounts.
- Follow the [schema lifecycle](specs/003-shared-quality/plan.md#runtime-data-and-consistency) for changes to PostgreSQL.

## Git delivery

- Use the [contribution language](CONTRIBUTING.md#contribution-language) on GitHub.
- Follow the [pull request](CONTRIBUTING.md#pull-requests) and [maintenance branch](CONTRIBUTING.md#production-hotfixes) workflows in the contribution guide.

## Verification

- Run the [applicable checks](README.md#verification) and report execution limits. Use the actual native or provider boundary for claims that depend on it.
- Follow the [accessibility qualification scope](specs/003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity).
