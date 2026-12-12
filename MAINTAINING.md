# Maintaining Blockout

Repository administrators start and retry delivery workflows. Organization administrators create release tags and maintenance branches. GitHub environment reviewers approve the corresponding jobs.

Choose a commit on `main` or `release/X.Y` with a successful **CI** push run and a passing `verify` job. For a server release or mobile candidate, create a signed, annotated `vX.Y.Z` tag on that commit, for example `git tag -s v2.1.0 <commit-sha>` then `git push origin refs/tags/v2.1.0`.

## Validate a candidate in preproduction

Optional before tagging. Run [Validate in preproduction](.github/workflows/validate-preproduction.yml) on the branch. Check the commit and manifest under **Summary → Artifacts**, approve **preproduction** and [verify the rollout](#verify-the-rollout). A tagged release builds its own images. The selected branch or tag must contain the workflow.

## Release a signed tag

1. Run [Release a signed tag](.github/workflows/release.yml) on the new tag. Set `previous_production_tag` to the **server tag actually running**, including after rollback. It must point to an earlier commit in the new tag's history. Use `initial` only for the first published release. Before building images, CI checks for breaking mobile API changes against that previous server tag. Review behavior with every supported client version as well.
2. Review the English draft notes and the tag, commit and three image digests in `release.json`. Approve **preproduction** and [verify the rollout](#verify-the-rollout).
3. While **Confirm production rollout** waits, manually promote those same digests using the private operations guide. Verify production before approving **production**. This confirmation lets Actions publish the GitHub release.

If the tag picker is unavailable, use `gh workflow run release.yml --ref v2.1.0 -f previous_production_tag=v2.0.1`.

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

- Reject pending promotion if checks fail. Inspect actual deployments, migrations and running digests before retrying. For transient failures use **Re-run failed jobs** on the same run. The whole preproduction job can repeat.
- Restore previous digests only if compatible with current data, schema and clients. Replacing images leaves data changes intact. For code or migration fixes, use a PR, passing push CI and a new signed tag.

## Build a mobile candidate

1. Run [Build mobile release](.github/workflows/mobile-release.yml) on a signed tag for `all`, `ios` or `android`. The tag sets the app version. A mobile-only tag does not change the running server tag. Check each EAS build ID, commit, version and increasing build number. After a partial failure, check EAS, then run the workflow again on the same tag for the missing platform only.
2. In `apps/mobile`, export `APP_VARIANT`, `EXPO_PROJECT_SLUG` and `EXPO_PROJECT_ID` from `build.production.env` in [eas.json](apps/mobile/eas.json). Export `BLOCKOUT_VERSION` to the tag version without `v`. [Submit](https://docs.expo.dev/eas/cli/#eas-submit) each build with `eas submit --profile internal --platform <ios|android> --id <build-id>`. Test the [signed upgrade](specs/014-v1-v2-transition/plan.md#cutover-and-recovery) with the serving API through TestFlight or Google Play internal testing.
3. Manually request review and release the tested binaries in the store consoles. Verify downloads in both stores before raising a [platform minimum](specs/013-administration-app-configuration/spec.md#minimum-versions-and-stores).
