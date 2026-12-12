# Human-directed integration

## Merge a pull request

1. Confirm the human request covers this PR and target. Fetch the current base and head. Check the diff, linked issue and remaining scope, ownership, required signatures, readiness, reviews, all conversations, mergeability and required checks. Before merging, recheck every closing reference. Replace a stale `Closes #N` with `Refs #N` when scope is partial or the target is no longer the default branch. Respect active worktrees and unrelated changes.
2. Inspect what changed on the base, including shared contracts and behavior. With non-strict checks on `main`, lag alone requires no sync or rerun for an unchanged, verified head. Update for strict protection, a conflict or a concrete integration risk. Merge the fetched base into the owned topic, signing where required, then push normally. Coordinate changes to shared branches. Never automatically rebase or force-push.
3. After a change to the PR, reassess affected reviews and verification. Require a successful `verify` on the current revision where configured. Block on pending, failed, stale or unverifiable required checks, missing required signatures or approvals, unresolved required conversations or outstanding actionable feedback. Never bypass protections.
4. Recheck the target and reviewed head immediately before merging. Use **Create a merge commit** as an authorized maintainer, matching the reviewed head SHA. If that method is unavailable, report the conflict. Do not substitute squash or rebase merge.
5. Confirm the GitHub merge and its commit on the fetched target. Check push CI on that exact commit separately, including the run and `verify` where present. Report failures or missing coverage. PR checks may cover only affected projects.
6. Verify linked issue state. Close only fully delivered, authorized work and release only your own assignment where applicable. Confirm automatic branch deletion or clean up the exact owned topic when safe. Preserve forks, shared branches, maintenance branches and active worktrees. Fast-forward a suitable clean local checkout when safe. Report the merge SHA, CI, issues, cleanup and remaining limits.

## Maintenance fixes

Use this exception when the project supports maintenance branches and current `main` contains changes that must wait. Confirm the server tag actually running, including after a rollback. An authorized administrator creates `release/X.Y` from that tag if absent. Use the running major and minor without leading zeros. For an existing branch, verify that it contains the deployed tag and review the intervening changes.

Open a `fix/…` PR into that maintenance branch. Sign every commit, including updates from the base. Require an up-to-date branch, strict `verify`, resolved conversations and a merge commit. Check push CI before handing off the patch.

Once the patch is live, use a fresh `fix/…` topic from current `main` and merge the deployed patch tag with a signed merge commit, for example `git merge --no-ff -S v2.0.2`. Open a linked return PR to `main`. Its merge needs explicit coverage too. After the merge, fetch and run `git merge-base --is-ancestor v2.0.2 origin/main` with the actual tag and upstream. Exit zero confirms preserved ancestry for the next release.

## Release handoff

For projects using signed release tags, verify a signed, annotated `vX.Y.Z` tag against its exact integration commit on `main` or `release/X.Y`. Require both a successful **push** CI run and a passing `verify` job for that commit. A PR run alone cannot qualify it.

Where supported, a mobile candidate can use that tag independently of a server release. A mobile-only tag leaves the running server baseline unchanged. Keep manual server promotion separate from its confirmation. Follow the project's release guide and permissions. A merge authorizes no hosted validation, tagging, build dispatch, deployment, promotion or publication.
