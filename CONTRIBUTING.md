# Contributing to Blockout

Blockout uses pull requests (PRs) to review changes before they enter the `main` branch. Read the [source terms](LICENSE.md) and use English for issues, PRs, reviews and commit messages.

## Before you start

Search [existing issues](https://github.com/blockoutproject/blockout/issues). For a new bug or proposal, choose an [issue form](https://github.com/blockoutproject/blockout/issues/new/choose). Use synthetic examples or non-sensitive public data. Keep credentials, personal data, private diagnostics and raw provider payloads out of GitHub. [Report security vulnerabilities privately](SECURITY.md).

For a change to how the app behaves, agree on the outcome in the issue first. Follow the [Spec Kit workflow](.specify/memory/constitution.md#spec-kit-integration) and update the [owning specification](README.md#specifications). For a visual change, describe the screens or journeys affected so maintainers can coordinate design review.

## Open your first pull request

1. **Start from `main`.** If you have write access, create a branch in this repository. Otherwise, click **Fork** on GitHub and work in your copy. If you already have a fork, use **Sync fork** before starting. Clone the repository you will push to. Use a short branch name in the form `type/lowercase-kebab-case`, such as `fix/retry-import` or `docs/local-setup`.
2. **Make and check the change.** Follow the [local setup](README.md#local-development), keep the change focused, and run the [relevant checks](README.md#verification). [Set up commit signing](https://docs.github.com/en/authentication/managing-commit-signature-verification/signing-commits) and sign your commits with `git commit -S`. Push the branch to the repository where you created it.
3. **Open the PR.** In Blockout, select **Pull requests → New pull request**. Set **base** to Blockout's `main` and **compare** to your branch. If you used a fork, click **compare across forks** and select your fork as the head repository. Use the title format `type: subject`, for example `fix: retry interrupted imports` or `docs: clarify local setup`. Explain what changed, link the issue, and list the checks you ran and any limits. Choose **Create draft pull request** if you're still working. Select **Ready for review** when the change is ready.
4. **Follow the checks and review.** Under **Checks**, look for `verify`. If it fails, open the failed job and push a correction to the same branch. The PR updates automatically. A maintainer may need to approve the first CI run from a fork. Keep the branch up to date if GitHub asks, respond to review comments and resolve conversations once addressed.
5. **Wait for the merge.** Once `verify` passes on the current revision and review is complete, a maintainer merges it into `main` with **Create a merge commit**. GitHub runs CI again on the merged commit. The PR title can appear in the release notes, so make it clear on its own.

Maintainers use the [release and hotfix guide](MAINTAINING.md) to qualify, publish and repair a release.
