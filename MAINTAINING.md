# Maintaining Blockout

Repository administrators start or retry delivery. Organization administrators manage release tags and maintenance branches. Environment reviewers authorize the protected jobs. During PR review, choose the [release notes label](.github/release.yml) on the PR itself.

## Validate a candidate in preproduction

1. Run [Deploy to preproduction](.github/workflows/validate-preproduction.yml) on `main` or `release/X.Y`. The branch must contain this workflow. Actions checks push CI and `verify` for the exact revision and builds the three images together. Check the revision and digests before approving **preproduction**.
2. [Verify the rollout](#verify-the-rollout). Test the supported store versions against the candidate API before replacing production. If a client would break, keep the old API available and add the compatible server behavior first.
3. Save the **Candidate ID** from the successful run summary. It identifies the manifest uploaded after deployment. A new attempt supersedes the earlier one. Requalify if the artifact expires. No public version is needed yet.

## Release a signed tag

1. Choose `vX.Y.Z` after qualification. Use [Create server release](#create-a-server-release-in-github) when configured. To sign locally, create an annotated tag on the candidate commit with `git tag -s v2.1.0 <commit-sha>` and `git push origin refs/tags/v2.1.0`. Use the maintenance branch's major and minor for a patch.
2. If you signed locally, run [Promote a signed server release](.github/workflows/release.yml) **on that tag**. Enter the Candidate ID and the **server tag actually running**, including after rollback. Use `initial` only before the first release. Actions checks ancestry and the mobile API against that baseline. It prepares a draft with generated notes and the three tested digests.
3. Review the draft, compare `release.json` with preproduction and confirm the baseline is still current. Follow the run summary.

| Mode             | Approval sequence                                                                                                                                      |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------ |
| Manual (default) | Promote those digests using the private operations guide. [Verify production](#verify-the-rollout), then approve **production** to publish.            |
| Automated        | Approve **production** to deploy those digests via Dokploy. [Verify production](#verify-the-rollout), then approve **release-publication** to publish. |

Keep manual promotion until the production identity, isolation, migration, readiness and recovery checks are qualified. Configure separate Dokploy resources, variables and a scoped `DOKPLOY_TOKEN` in each deployment environment. Require maintainer review without administrator bypass. Allow self-review for a solo maintainer. Restrict **production** and **release-publication** to `v*` tags. Only then set the repository variable `DOKPLOY_PRODUCTION_ENABLED` to `true` for new runs.

## Verify the rollout

Before approving preproduction or promoting to production, check the old backend against the migrated schema and the old collector against the new backend. If either is incompatible, stop the collector, then the backend, before migration. Use the [schema checks](specs/003-shared-quality/quickstart.md#data-and-schema) for migrations. Keep [admitted mobile versions compatible](specs/003-shared-quality/contracts/README.md#compatibility-and-coordinated-changes).

In each environment, compare the actual images with the manifest and check these steps in order.

1. Confirm Liquibase completed and the expected changesets applied.
2. Verify one serving backend and HTTPS `/health` reporting `UP`.
3. Confirm one collector registered and polled the backend. Test search and access to retained data and images. Record the results privately.

## Patch production and bring the fix back to main

When `main` contains unrelated changes, branch `release/X.Y` from the running server tag. If the branch already exists, verify it contains that tag and review the intervening changes. Sign every commit on a maintenance PR. Merge a `fix/…` PR there and release the patch after push CI passes.

From current `main`, create a `fix/…` branch, merge the live patch tag with `git merge --no-ff -S v2.0.2` and open a linked PR to `main`. Use **Create a merge commit**. Fetch `main` and confirm `git merge-base --is-ancestor v2.0.2 origin/main` exits zero.

## Resume a failed server run

- Reject pending promotion if checks fail. Inspect actual deployments, migrations and running digests before retrying. A timeout can leave Dokploy running. Use **Re-run failed jobs** only after reconciliation. Retrying deployment can repeat migrations and replacement. Check the draft before retrying publication.
- Resume the original promotion run with its approved digests. Repeating preproduction invalidates the old Candidate ID for new runs. If requalification is needed after drafting, use a fresh tag. Never move a tag or replace an existing manifest.
- Restore previous digests only if compatible with current data, schema and clients. Replacing images leaves data changes intact. For code or migration fixes, use a PR, passing push CI and a new signed tag.

## Build a mobile candidate

A mobile-only release can use its own signed tag on a commit with passing integration push CI and `verify`. If TestFlight or Play testing fails while installed versions still work, hold the mobile release and fix the candidate. Keep the compatible server in place.

1. Run [Build mobile release](.github/workflows/mobile-release.yml) on a signed tag for `all`, `ios` or `android`. The tag sets the app version. A mobile-only tag does not change the running server tag. Check each EAS build ID, commit, version and increasing build number. After a partial failure, check EAS, then run the workflow again on the same tag for the missing platform only.
2. In `apps/mobile`, export `APP_VARIANT`, `EXPO_PROJECT_SLUG` and `EXPO_PROJECT_ID` from `build.production.env` in [eas.json](apps/mobile/eas.json). Export `BLOCKOUT_VERSION` to the tag version without `v`. [Submit](https://docs.expo.dev/eas/cli/#eas-submit) each build with `eas submit --profile internal --platform <ios|android> --id <build-id>`. Test the [signed upgrade](specs/014-v1-v2-transition/plan.md#cutover-and-recovery) with the serving API through TestFlight or Google Play internal testing.
3. Manually request review and release the tested binaries in the store consoles. Verify downloads in both stores before raising a [platform minimum](specs/013-administration-app-configuration/spec.md#minimum-versions-and-stores).

## Create a server release in GitHub

Run [Create server release](.github/workflows/create-server-release.yml) on the candidate's original `main` or `release/X.Y` branch. Enter the **Candidate ID** (the qualified manifest artifact ID), `vX.Y.Z` and the running server tag or `initial`. Check the candidate commit before approving **release-signing**. The workflow signs that commit and starts [the tagged release](.github/workflows/release.yml). If dispatch fails, first check whether the tagged run started. Retry with the same inputs only if it did not. The workflow reuses an existing signed tag only when GitHub verifies it for that commit.

An organization administrator handles the one-time setup.

- Install a dedicated GitHub App on this repository with **Contents** and **Actions** write access. Allow the App to bypass only the `v*` creation restriction. Keep update and deletion restrictions separate. Set the repository variable `RELEASE_APP_BOT` to the exact `<app-slug>[bot]` login.
- Restrict `release-signing` to `main` and `release/*` branches, require maintainer approval, disable administrator bypass and allow self-review for a solo maintainer. Store `RELEASE_APP_CLIENT_ID` and `RELEASE_SIGNING_EMAIL` as environment variables and `RELEASE_APP_PRIVATE_KEY` and `RELEASE_SIGNING_KEY` as environment secrets. Use a dedicated, non-interactive ASCII-armored GPG private key. [Register its public key and verified tagger email](https://docs.github.com/en/authentication/managing-commit-signature-verification/associating-an-email-with-your-gpg-key) on the signing account.
