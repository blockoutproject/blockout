# Contributing to Blockout

The [source terms](LICENSE.md) describe what you can do with the code and the terms that apply to accepted contributions.

## Issues

Search [existing issues](https://github.com/blockoutproject/blockout/issues) before choosing an [issue form](https://github.com/blockoutproject/blockout/issues/new/choose). Use synthetic examples or non-sensitive public data. Keep personal data, credentials, private diagnostics and raw provider payloads out of public issues and pull requests. Report security vulnerabilities [privately](SECURITY.md).

For a change to intended behavior, agree on the outcome in the issue before implementing it. Follow the [Spec Kit workflow](.specify/memory/constitution.md#spec-kit-integration) and update the [owning specification](README.md#specifications) and affected artifacts.

For a visual change, describe the affected user journeys so maintainers can coordinate design review.

## Pull requests

1. Start a short-lived branch from `main`. If you lack write access, [fork the repository](https://docs.github.com/en/pull-requests/collaborating-with-pull-requests/working-with-forks/fork-a-repo) and create the branch in your copy.
2. Keep the change focused, [sign your commits](https://docs.github.com/en/authentication/managing-commit-signature-verification/signing-commits) and run the [checks that apply](README.md#verification).
3. Push your branch and open a pull request to `main`. Link the issue if there is one, and record what you checked and any limits. Use a draft if the change is still in progress.

GitHub requires the branch to be up to date, the `verify` check to pass and review conversations to be resolved before merge. A maintainer may need to approve the first CI run from your fork.

## Production hotfixes

Maintainers use `release/<major>.<minor>` when a deployed version needs a fix on its own version line. Confirm the deployed revision and its signed tag. An organization administrator creates a missing branch at the tagged commit after GitHub Actions `verify` has passed on that exact commit.

If the branch already exists, confirm the deployed commit is an ancestor. Before qualification, review the entire diff from the deployed commit to the candidate so that it contains only changes intended for this release.

1. If the branch lacks release-branch CI, start there and open a PR to the release branch with the workflow changes needed to run `verify`. Merge it after `verify` passes and check the CI run on the resulting branch push.
2. Start the fix from the release branch and open a focused PR back to it. Reference the issue and record the regression checks. When the fix also applies to `main`, open a linked PR from `main` and cherry-pick or adapt the fix.

## Publishing versions

Maintainers check `verify` and the release qualification for the exact commit on `main` or the maintenance branch. For a version that will be maintained on its own line, create its release branch from the verified release commit while preparing that release.

Create a signed version tag on the qualified commit, such as `2.0.1`. Publish a [GitHub Release](https://github.com/blockoutproject/blockout/releases) with notes for each public version tag. Select the signed tag when drafting the release. Deployment is a separate operation.

Summarize what changed for users and operators. Group significant changes into features, fixes, and other changes as needed. Call out any breaking changes or migration steps and link relevant public pull requests or issues.

Compare with the previous published version. For a maintenance release, use the previous tag in that series. [GitHub's generated notes](https://docs.github.com/en/repositories/releasing-projects-on-github/automatically-generated-release-notes) can supply pull request links and a full comparison. Check the draft against the diff before publishing. For the first release in the repository, describe what the initial version contains.
