---
name: github-delivery
description: "Triage GitHub issues, prepare and review pull requests, verify human-requested merges and assess maintenance fixes or release eligibility."
---

# GitHub delivery

Read the repository guidance, contribution and maintenance guides, templates, CI and live branch rules. Check remotes, write access, current branches and worktrees. The repository's workflow, including branch and title formats, takes precedence over personal defaults. Enforce all actual protections. Preserve existing authorization within its scope. Publishing, assigning, contacting others and marking ready require authority for those actions. Only an explicit human merge request authorizes integration.

## Scope and decisions

Start with the current request and the project's governing specifications, plans and accepted decisions. Use issue history to clarify a decision, blocker or prior result. A report, passing check or closed issue alone establishes no approval. If evidence challenges an accepted decision, explain the consequences and obtain the required agreement before changing it.

Keep scope, dependencies and acceptance criteria readable in the issue. Link owning artifacts and durable reports. Retain historical evidence and distinguish proposals, approvals and superseded decisions. Record the approved scope, source, revision and reservations. Keep routine iterations in chat. Publish concise review handoffs, decisions, material findings or blockers when authorized.

For design-only work, link the artifact and revision under review, follow project approval gates and track ownership where useful. Keep private design material in its approved location. A delivery milestone cannot certify unreviewed design.

## Triage and ownership

Search existing issues, blockers, assignments, overlapping PRs and active work before proposing a task. Recommend an open, unblocked, available issue with reasons. Read-only selection makes no claim. Recheck before starting. Reuse an authorized issue and leave blocked work pending. Never take over another assignee's work.

- For a small correction that preserves agreed intent, go straight to a PR where allowed. Use the repository's issue form for bug reports and proposals. Agree on behavior changes in the issue first and follow the owning specification process. Describe affected journeys for visual changes. Report vulnerabilities through the private channel.
- For maintainer work, prefer a linked tracking issue and a draft during implementation. Create authorized tracking where needed. Self-assign the authenticated user only when the project or task uses assignment to claim work. Release your own claim when abandoning it and report what remains.
- Follow local issue and draft requirements even for documentation. Keep personal assignment and draft preferences optional for external contributors.

## Prepare the pull request

Start from current upstream `main` unless the project specifies another integration base. For a production patch or its return, read [maintenance fixes](references/merge.md#maintenance-fixes) before branching. With write access, use a topic in the repository. Otherwise sync an existing fork or create one when authorized and push there. Preserve local changes.

Use English on GitHub and in commits under this convention. Keep public artifacts to synthetic or non-sensitive public data. Exclude credentials, personal data, private diagnostics and raw provider payloads.

- Prefer a short `type/lowercase-kebab-case` topic such as `fix/retry-import` and a self-contained `type: subject` PR title suitable for release notes. Common types include `feat`, `fix`, `docs`, `chore`, `refactor`, `test`, `ci`, `build`, `perf`, `style` and `revert`. Follow local syntax for optional scopes or breaking changes. These are recommendations unless enforced locally. No issue number is inherent to the format.
- Keep commits focused. For PRs into `main`, signing ordinary commits is recommended (`git commit -S`) and optional unless local policy requires it. Sign every commit for a PR into `release/X.Y`.
- Run applicable checks on the final tree. Report what passed, failed, was skipped or was unavailable, with the remaining risk. Verify affected consumers and actual native or provider behavior for claims that depend on them. Mocks, startup and exports prove only what they exercise.
- Confirm the upstream base and actual head repository and branch. Use the PR template. Explain the change, link any issue and give verification and limits. Use `Closes #N` for complete delivery to the default branch and `Refs #N` for partial work or another target. Explain outstanding scope.
- Open a draft for work in progress or when requested or required. Mark ready when reviewable and authorized. Follow PR checks (including `verify` where configured) and review. A maintainer may need to approve fork CI. Correct failures on the same branch and resolve conversations once addressed.

## Visual evidence in pull requests

For visible UI changes, attach representative captures of the running PR revision in a top-level PR Conversation comment. Prefer `gh pr comment --attach` when available. Verify the comment and attachment URLs. Identify commit or build, scenario, platform and relevant viewport. Cover changed states, layouts or themes and add before/after views or a recording when useful.

Keep captures out of Git. Local paths and chat images cannot serve as PR attachments. If execution, capture or upload is unavailable, state the reason and unverified scope in the PR. Respect stricter project gates. Captures demonstrate the observed rendering or interaction only. Nonvisual changes need no unrelated screenshots.

## Integration

For an explicit human merge request, follow [merge verification and cleanup](references/merge.md). The merge request includes marking a draft ready for review unless the human separates those decisions. Otherwise stop at the authorized handoff and leave integration to a maintainer. For release eligibility questions, read the [release handoff](references/merge.md#release-handoff). Completing one issue grants no permission to claim another, promote, tag, deploy or publish a release.
