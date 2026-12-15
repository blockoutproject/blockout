# Maintaining Blockout

Repository administrators start or retry delivery. Organization administrators manage release tags and maintenance branches. During PR review, choose the [release notes label](.github/release.yml) on the PR itself.

## Validate a candidate in preproduction

1. Run [Deploy to preproduction](.github/workflows/validate-preproduction.yml) on `main` or `release/X.Y`. Actions checks push CI and `verify`, then builds all three images at that commit.
2. Check the revision, digests and [migration prerequisites](#verify-the-rollout) before approving **preproduction**.
3. [Verify the rollout](#verify-the-rollout) and test the API with supported store versions. If an installed client would break, restore compatibility before promoting. Save the **Candidate ID** from the run summary.

## Release a signed tag

Choose `vX.Y.Z` after qualification. Match the branch's major and minor for a maintenance patch. Supply the Candidate ID and the **server tag actually running**, including after rollback.

- **GitHub** — Run [Create server release](.github/workflows/create-server-release.yml) on the candidate's original branch. Check the commit before approving **release-signing**. Actions signs the tag and starts promotion.
- **Local signing** — Tag the candidate commit with `git tag -s v2.1.0 <commit-sha>` and `git push origin refs/tags/v2.1.0`. Run [Promote a signed server release](.github/workflows/release.yml) on that tag.

Both paths check ancestry and mobile API compatibility. Review the draft notes, compare `release.json` with the candidate and confirm the baseline is still current.

| Mode             | Approval sequence                                                                                                                           |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------- |
| Manual (default) | Promote those digests using the private operations guide. [Verify production](#verify-the-rollout), then approve **production** to publish. |
| Automated        | Approve **production** to deploy via Dokploy. [Verify production](#verify-the-rollout), then approve **release-publication** to publish.    |

## Verify the rollout

Before manual or automated deployment, mount a separate persistent volume at `/app/logs` on each environment's backend. The [Dokploy script](.github/scripts/dokploy.sh) updates the application image only. When using the [Compose file](infra/dokploy/compose.yaml), set `BACKEND_CLEANUP_LOG_VOLUME` to that external volume before running either profile.

Restrict access to the backend and authorized cleanup operators. Check directory ownership (UID 10001, mode `0700`) and file write access, including on existing volumes. The backend cannot start if the private file fails to open. Verify persistence across container replacements separately. Exclude the volume from ordinary log shipping, alerts and support notifications.

Confirm the source environment and handling of all copies, including existing console and file copies from earlier versions. Remove references once resolved unless another obligation applies. Account for the open file when rotating or removing evidence. The [F05 cleanup procedure](specs/005-accounts-identity/plan.md#erasure-and-manual-resolution) sets the purpose. Record access and removal decisions privately.

Before either rollout, check the old backend against the migrated schema and the old collector against the new backend. If either is incompatible, stop the collector, then the backend, before migration. Use the [schema checks](specs/003-shared-quality/quickstart.md#data-and-schema) for migrations. Keep [admitted mobile versions compatible](specs/003-shared-quality/contracts/README.md#compatibility-and-coordinated-changes).

In each environment, compare the actual images with the manifest and check these steps in order.

1. Confirm Liquibase completed and the expected changesets applied.
2. Verify one serving backend and HTTPS `/health` reporting `UP`.
3. Confirm one collector registered and polled the backend. Test search and access to retained data and images. Record the results privately.

## Patch production and bring the fix back to main

When `main` contains unrelated changes, branch `release/X.Y` from the running server tag. If the branch already exists, verify it contains that tag and review the intervening changes. Sign every commit on a maintenance PR. Merge a `fix/…` PR there and release the patch after push CI passes.

From current `main`, create a `fix/…` branch, merge the live patch tag with `git merge --no-ff -S v2.0.2` and open a linked PR to `main`. Use **Create a merge commit**. Fetch `main` and confirm `git merge-base --is-ancestor v2.0.2 origin/main` exits zero.

## Resume a failed server run

- If dispatch fails, check whether promotion started before retrying with the same inputs. Signing accepts an existing tag only when GitHub verifies it for that commit.
- Reject promotion if checks fail. A timeout can leave Dokploy running. Inspect deployments, migrations and running digests before **Re-run failed jobs**. Deployment retries can repeat migrations and replacement.
- Resume promotion on its original run. Re-running the same preproduction run supersedes its Candidate ID. Requalify expired artifacts. If a draft needs a different candidate, use a fresh tag. Never move a tag or replace a manifest.
- Restore previous digests only if compatible with current data, schema and clients. Replacing images leaves data changes intact. For code or migration fixes, use a PR, passing push CI and a new signed tag.

## Build a mobile candidate

A mobile-only tag requires passing push CI and `verify` and leaves the server baseline unchanged. If TestFlight or Play testing fails while installed versions still work, hold the mobile release and fix the candidate.

1. Run [Build mobile release](.github/workflows/mobile-release.yml) on a signed tag for `all`, `ios` or `android`. The tag sets the app version. Check each EAS build ID, commit, version and increasing build number. After a partial failure, check EAS, then run the workflow again on the same tag for the missing platform only.
2. In `apps/mobile`, export `APP_VARIANT`, `EXPO_PROJECT_SLUG` and `EXPO_PROJECT_ID` from `build.production.env` in [eas.json](apps/mobile/eas.json). Export `BLOCKOUT_VERSION` to the tag version without `v`. [Submit](https://docs.expo.dev/eas/cli/#eas-submit) each build with `eas submit --profile internal --platform <ios|android> --id <build-id>`. Test the [signed upgrade](specs/014-v1-v2-transition/plan.md#cutover-and-recovery) with the serving API through TestFlight or Google Play internal testing.
3. Manually request review and release the tested binaries in the store consoles. Verify downloads in both stores before raising a [platform minimum](specs/013-administration-app-configuration/spec.md#minimum-versions-and-stores).

## Configure delivery

Require maintainer approval for protected jobs, allow self-review for a solo maintainer and disable administrator bypass. Restrict **preproduction** to `main` and `release/*` branches and **production** and **release-publication** to `v*` tags.

Keep production manual until separate Dokploy resources, scoped environment credentials (`DOKPLOY_TOKEN`), migrations, readiness and recovery are qualified. Only then set the repository variable `DOKPLOY_PRODUCTION_ENABLED` to `true`.

For signing in Actions, restrict **release-signing** to the same branches as preproduction. Use a dedicated identity, with the following one-time setup.

- Install a GitHub App on this repository with **Contents** and **Actions** write access. Allow only the `v*` creation exception. Keep update and deletion restrictions intact. Set the repository variable `RELEASE_APP_BOT` to `<app-slug>[bot]`.
- In **release-signing**, configure variables `RELEASE_APP_CLIENT_ID` and `RELEASE_SIGNING_EMAIL` and secrets `RELEASE_APP_PRIVATE_KEY` and `RELEASE_SIGNING_KEY`. Use a dedicated non-interactive ASCII-armored GPG key. [Register its public key and verified tagger email](https://docs.github.com/en/authentication/managing-commit-signature-verification/associating-an-email-with-your-gpg-key) on the signing account.
