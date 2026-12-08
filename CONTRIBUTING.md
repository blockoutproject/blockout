# Contributing to Blockout

The [source terms](LICENSE.md) describe what you can do with the code and the terms that apply to accepted contributions.

## Contribution language

Use English for GitHub issue and pull request titles and descriptions, comments, reviews, commit messages, and release notes.

## Issues

Search [existing issues](https://github.com/blockoutproject/blockout-next/issues) before choosing an [issue form](https://github.com/blockoutproject/blockout-next/issues/new/choose). Use synthetic examples or non-sensitive public data. Keep personal data, credentials, private diagnostics and raw provider payloads out of public issues and pull requests. Report security vulnerabilities [privately](SECURITY.md).

For a change to intended behavior, agree on the outcome in the issue before implementing it. Follow the [Spec Kit workflow](.specify/memory/constitution.md#spec-kit-integration) and update the [owning specification](README.md#specifications) and affected artifacts.

For a visual change, describe the affected user journeys so maintainers can coordinate design review.

## Pull requests

1. Start a short-lived branch from `main` and use `type/lowercase-kebab-case`, such as `feat/import-retry` or `chore/update-ci`. If you lack write access, [fork the repository](https://docs.github.com/en/pull-requests/collaborating-with-pull-requests/working-with-forks/fork-a-repo) and create the branch in your copy.
2. Keep the change focused, [sign your commits](https://docs.github.com/en/authentication/managing-commit-signature-verification/signing-commits) and run the [checks that apply](README.md#verification).
3. Open a pull request to `main`. Link the issue if there is one, and record what you checked and any limits. Use a draft if the change is still in progress.

Write a [Conventional Commit](https://www.conventionalcommits.org/en/v1.0.0/) PR title in English. Use titles such as `feat: add saved filters`, `fix: retry collector startup`, `docs: clarify local setup`, or `chore(deps): update dependencies`.

The PR title becomes a release note. During review, maintainers can label the PR `enhancement`, `bug`, `documentation`, or `dependencies` to group it in the notes.

CI checks the branch name and the PR title. Dependabot uses GitHub's generated branch names. GitHub requires the branch to be up to date, the `verify` check to pass and review conversations to be resolved before merge. A maintainer may need to approve the first CI run from your fork.

## Maintenance fixes

When a project administrator directs a fix to a maintained version, start from its `release/<major>.<minor>` branch and open the PR against that branch. If the fix also applies to `main`, open a linked PR with the corresponding change.

Project administrators manage release branches, version tags, publication and deployment.
