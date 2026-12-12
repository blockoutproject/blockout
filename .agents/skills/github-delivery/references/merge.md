# Human-directed integration

## Merge a pull request

1. Confirm the human request covers this PR and target. Fetch the current base and head. Check the diff, linked issue and remaining scope, ownership, signatures, readiness, reviews, all conversations, mergeability and required checks. Before merging, recheck every closing reference. Replace a stale `Closes #N` with `Refs #N` when scope is partial or the target is no longer the default branch. Respect active worktrees and unrelated changes.
2. If the branch must catch up, merge the fetched base into the owned topic with a signed merge commit, for example `git merge --no-ff -S origin/main` when that is the upstream base. Resolve semantic conflicts, push normally and recheck the resulting tree. Coordinate updates to others' branches. Do not automatically rebase or force-push.
3. Reassess affected reviews and verification after any change. Wait for successful current PR checks including strict `verify` where configured. A stale green run, pending, failed or unverifiable required check, missing required signature or approval, unresolved required conversation or outstanding actionable feedback blocks integration. Never bypass protections.
4. Recheck the target and reviewed head immediately before merging. Use **Create a merge commit** as an authorized maintainer, matching the reviewed head SHA. If that method is unavailable, report the conflict. Do not substitute squash or rebase merge.
5. Confirm the GitHub merge and its commit on the fetched target. Check push CI on that exact commit separately, including the run and `verify` where present. Report failures or missing coverage. PR checks may cover only affected projects.
6. Verify linked issue state. Close only fully delivered, authorized work and release only your own assignment where applicable. Confirm automatic branch deletion or clean up the exact owned topic when safe. Preserve forks, shared branches, maintenance branches and active worktrees. Fast-forward a suitable clean local checkout when safe. Report the merge SHA, CI, issues, cleanup and remaining limits.

## Maintenance fixes

Use this exception when the project supports maintenance branches and current `main` contains changes that must wait. Confirm the tag actually running, including after a rollback. An authorized administrator creates `release/X.Y` from that tag if absent. Use the running major and minor without leading zeros. For an existing branch, verify that it contains the deployed tag and review the intervening changes.

Open a `fix/…` PR into that maintenance branch. Apply the same merge gates and check push CI. Follow the project release guide under separate authority. A merge grants no permission to validate in a hosted environment, sign a tag, promote, deploy or publish anything.

Once the patch is live, use a fresh `fix/…` topic from current `main` and merge the deployed patch tag with a signed merge commit, for example `git merge --no-ff -S v2.0.2`. Open a linked return PR to `main`. Its merge needs explicit coverage too. After the merge, fetch and run `git merge-base --is-ancestor v2.0.2 origin/main` with the actual tag and upstream. Exit zero confirms preserved ancestry for the next release.
