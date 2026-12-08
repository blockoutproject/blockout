# Maintaining Blockout

Repository administrators start and retry the workflows below. Organization administrators create release tags. The reviewers configured in GitHub approve deployments.

## Validate a candidate in preproduction

1. Open **Actions → CI** and find a successful **push** run for the commit you want to test on `main` or `release/X.Y`. The run and its `verify` job must pass.
2. Open **Actions → Validate in preproduction → Run workflow** and select that branch. Check that the run resolved the intended commit. There are no fields to fill in.
3. In the run, check the manifest under **Summary → Artifacts**, then use **Review deployments → preproduction → Approve and deploy**. Test the change and confirm the running images match the manifest.

The workflow must exist on the selected branch. The GitHub `preproduction` environment allows the branch `main`, branches `release/*` and tags `v*`.

## Release a signed tag

1. Once the candidate passes, create and push a signed, annotated tag such as `v2.1.0` on that exact commit. Use `git tag -s v2.1.0 <commit-sha>` and `git push origin refs/tags/v2.1.0`. Confirm which tag is actually running in production, including after a rollback. Use the private operations guide to check.
2. Open **Actions → Release a signed tag → Run workflow**. Select the **new** tag. For the release notes, enter the **running production tag**, which must point to an earlier commit in the new tag's history in this repository. If the tag picker is unavailable, use GitHub CLI. Use `initial` only for the first published release in a repository.

   ```sh
   gh workflow run release.yml --repo blockoutproject/blockout --ref v2.1.0 \
     -f previous_production_tag=v2.0.1
   ```

3. In **Releases**, review the draft notes in English and the attached `release.json`. Maintainers can group PRs using the labels `enhancement`, `bug`, `documentation` and `dependencies`. The manifest records the tag, commit and exact images. In the run, approve **preproduction** and verify this build. The tagged run builds the images it will promote.
4. When **Confirm production rollout** is waiting, use the private operations guide to promote those same images and verify what is running. Then approve **production** in the run. Actions publishes the notes and manifest in **Releases**. If a mobile build is needed, run **Build mobile release** on that published tag.

## Patch production and bring the fix back to main

When `main` contains changes that should wait, create the maintenance branch from the **tag actually running**. For example, from `v2.0.1` create `release/2.0` if it does not exist. An organization administrator creates the branch. For an existing branch, check that it contains the deployed tag and review the changes since that tag.

Open a `fix/…` PR into the maintenance branch. After merge and successful push CI, follow the validation and release steps above with the patch tag. If the maintenance branch predates **Validate in preproduction**, bring the workflow change onto the branch through a PR or use the tagged release's preproduction step.

Once the patch is live, create a new `fix/…` branch from current `main`, merge the patch tag into it, and open a linked PR to `main`. Use a signed merge commit on the branch, for example `git merge --no-ff -S v2.0.2`, and **Create a merge commit** on GitHub. After merging, fetch `main` and check `git merge-base --is-ancestor v2.0.2 origin/main`. Exit code zero confirms that the next release can use this patch as its notes base.

## Resume a failed run

- Open the failed job in **Actions**. After fixing an environment or transient problem, use **Re-run jobs → Re-run failed jobs** on the same run so successful jobs retain their outputs. If deployment might have partially run, check what is active before retrying.
- If testing fails while the run is waiting for production, reject the production approval. If the code must change, fix it by PR, run CI on the new commit and use a new signed tag if the original tag was already pushed. Use the tag actually running as the notes base.
