# Contributing to Blockout

Blockout uses pull requests (PRs) to review changes before they enter the `main` branch. Read the [source terms](LICENSE.md) and use English for issues, PRs, reviews and commit messages.

## Before you start

Looking for a first task? [Check for good first issues](https://github.com/blockoutproject/blockout/contribute). For a small correction that preserves intended behavior, you can open a PR directly.

To report a bug or propose a change, search [existing issues](https://github.com/blockoutproject/blockout/issues) before choosing an [issue form](https://github.com/blockoutproject/blockout/issues/new/choose). [Report security vulnerabilities privately](SECURITY.md).

Use synthetic examples or non-sensitive public data. Keep credentials, personal data, private diagnostics and raw provider payloads out of GitHub.

For changes to intended behavior, agree on the outcome with the maintainer in the issue first. Link the [owning specification](README.md#specifications) and describe the affected journeys. The maintainer coordinates the [Spec Kit workflow](.specify/memory/constitution.md#spec-kit-integration), including updates to the specification, plan, tasks and contracts as needed. For material UI changes, the maintainer approves the design direction and final design before planning.

## Open your first pull request

1. **Start from `main`.** Fork the repository or sync your existing fork, then clone it. If you have write access, you can work in the main repository. We recommend a short `type/lowercase-kebab-case` branch name such as `fix/retry-import`.
2. **Check your change.** Follow the [local setup](README.md#local-development) and run the [relevant checks](README.md#verification). You can contribute without Codex or access to hosted environments. [Signing commits](https://docs.github.com/en/authentication/managing-commit-signature-verification/signing-commits) is optional for `main` and required for maintenance PRs to `release/X.Y`. Push your branch.
3. **Open a PR against Blockout's `main`.** Use **compare across forks** to select your branch. We recommend a `type: subject` title such as `fix: retry interrupted imports` for the release notes. Explain what changed, link any related issue, identify third-party material and its terms, and list the checks you ran and any limits.
4. **Follow the review.** The maintainer may need to approve CI runs from a fork. Look for `verify` under **Checks**, push fixes to the same branch and resolve review comments. If you change the target branch, reopen the PR or push an update to test against the new base.
5. **Leave the merge to the maintainer.** The maintainer reviews the current revision, requests an update if another merge affects it, coordinates any private checks and merges with **Create a merge commit** once `verify` passes. GitHub runs CI again on the merged commit.

The maintainer uses the [release and hotfix guide](MAINTAINING.md) to qualify, publish and repair a release.
