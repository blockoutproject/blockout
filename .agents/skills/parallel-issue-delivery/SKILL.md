---
name: parallel-issue-delivery
description: "Coordinate an explicitly requested batch of independent GitHub issues in isolated Codex worktrees, with fresh reviews and sequential integration of authorized PRs."
---

# Parallel issue delivery

Use this personal workflow only for an explicitly requested parallel batch or its coordination. Repository contribution rules, branch protections and the authorized scope govern each task. Separate conversations and review rounds are maintainer practices, never extra conditions for external contributors.

## Select or resume the batch

- Read repository instructions, delivery policy, owning specifications and any relevant installed skills. Inspect current issues, native blockers, assignees, PRs, branches, worktrees and existing task conversations before proposing work.
- Propose a bounded set of independently deliverable issues. Explain prerequisites, scope, shared files, generated contracts and shared runtime resources. Do not fill a numerical quota or confuse an epic, partially delivered task or pending provider qualification with a ready implementation issue.
- Prefer a common, fetched integration revision (normally `main`, unless local policy says otherwise). Separate dependent work into stages. Worktrees isolate edits but still share contracts, services and eventual integration.
- Present the proposed batch and material tradeoffs, then await approval unless that exact batch is already authorized. Do not claim issues during read-only selection.
- On resume, reconstruct actual state from GitHub, Git and existing conversations. Reuse issue, task and PR identities. Verify delivery and outstanding evidence independently of messages and issue status.

## Launch approved tasks

Use available native tools and respect any limits on delegation. For an authorized launch, create one implementation conversation and managed worktree per approved issue from the intended integration revision. Name the conversation `#<number> — <exact issue title>`. If these capabilities are unavailable, report the limit and supply usable task prompts. Do not claim to have launched work or build an orchestration service.

Begin each task conversation with a short, plain-language explanation of the problem, intended outcome and practical benefit. Write for a technically literate reader who is unfamiliar with the project. Introduce only the concepts needed to understand the task, before implementation details, commands or progress reporting.

Include the following in each task handoff.

- Repository/worktree, issue, base revision, agreed scope and the project's source for its acceptance criteria.
- Accepted decisions, explicit checklist exceptions and unresolved evidence limits, with their approval source. Do not silently convert proposals into approvals.
- Applicable skills, permitted external actions, target branch, PR readiness and review protocol. Request one goal per task when goals are included in the approved batch. Never invent a token budget or mark incomplete work complete.
- Ownership of shared files/resources and any intended integration order. Keep edits within the issue. Never stop another task's services or edit its worktree.

Recheck blockers, competing work and ownership before starting. Claim only where authorized and applicable. Never overwrite another assignee. Keep model settings at the user's defaults unless explicitly requested otherwise. Carry the actual human authorization into delegated tasks, including any authorization to send coordination messages. Delegation itself grants no new authority.

## Allocate shared runtime resources

When tasks need local services or native devices, record each resource's owner, exact device ID, ports and worktree in the conversation before use. Inspect existing allocations instead of choosing the next apparently available default independently. Use native device, port and output selection. Keep build outputs local to each worktree. If a resource cannot be isolated, serialize that phase while other work continues. Do not introduce a lock service or committed allocation registry.

For concurrent iOS and Android checks, assign distinct devices and development-server ports. Use the iOS simulator UDID or Android ADB serial explicitly. Target devices explicitly rather than using a shared `booted` alias or the most recently opened device. Desktop mouse/keyboard automation shares focus even with separate simulators. Serialize those interactive checks unless the available tool demonstrably controls a specific device independently. Bound concurrency to the host's actual capacity, and release only resources owned by the task.

## Review each implementation independently

The personal default is two rounds of two independent reviewers. Before the first round, run the affected checks and review handwritten tests against the project's conventions. Consult an installed testing skill when it applies.

For each round, spawn two new reviewer subagents with fresh contexts, without inheriting the author's conversation. When available, use `fork_turns="none"`. Disclose unavailable reviewers or context isolation. Give both the same stable revision/tree, diff base, issue scope, raw requirements, applicable guidance and factual evidence limits. Do not supply the author's verdict, earlier findings or another reviewer's conclusions. Keep the tree stable until both reviewers finish.

- Reviewer A examines requirements, behavior, failures, integration boundaries and meaningful test coverage.
- Reviewer B examines KISS, documented native library usage, responsibilities, duplication, naming and skill/convention compliance.

Reviewers do not modify files or launch further agents. They return actionable findings with file/line, concrete scenario and impact, supporting evidence, and the smallest justified correction with its tradeoffs. They may report no findings. Documentation-only reviews examine operational accuracy, applicability and evidence claims rather than inventing runtime tests.

After both reports, the implementation owner verifies every finding. Correct demonstrated defects, simplify where justified and explain rejected substantive suggestions. Preserve accepted requirements and useful tests. Use official documentation for disputed library behavior and the project's installed versions. Do not add speculative guards, duplicate state or custom machinery to anticipate hypothetical library defects; if a required guarantee exceeds native behavior, expose the concrete tradeoff instead of silently weakening it.

Recheck affected behavior after corrections, then run the second round with two entirely new reviewers. Extra focused review is warranted when the final corrections materially alter behavior/structure or leave a concrete concern. Do not seek a finding quota, loop indefinitely or repeatedly run broad checks without changes or unresolved concerns.

## Verify and deliver

Apply the contribution guide, CI, branch protections and an installed delivery skill where applicable. Prefer short conventional topics such as `perf/reduce-reads` and self-contained PR titles such as `perf: reduce repeated reads`. Treat naming and ordinary commit signing as recommendations unless required locally. For `release/X.Y` targets, require signed commits and strict verification. Link each issue in its PR. Keep drafts for work in progress or where required or requested. Attach each PR to its task when available.

Open with the problem and outcome in plain language. Record actual checks, review coverage, unresolved risks and evidence limits in the existing PR. Keep public evidence synthetic or non-sensitive. Verify each affected boundary on the final tree, including real devices or providers for claims that depend on them. Distinguish failures, skips and unavailable checks. Mocks, exports, startup and synthetic launches alone cannot establish design approval, real device behavior or provider delivery.

Integrate only PRs explicitly authorized for merge by a human, one at a time in dependency order. Use the following sequence for each PR.

1. Fetch the actual base again, including earlier merges. Reassess shared contracts, behavior and conflicts even if Git reports a clean merge. With non-strict checks, leave an unchanged, verified topic alone when only unrelated work landed. If the target requires an update or a conflict or concrete integration risk arises, merge the base into the owned topic, sign where required and push normally. Avoid automatic rebases and force-pushes.
2. Repeat affected review and verification on changed PRs. Require green checks for the current PR head (including `verify` where configured), applicable signatures, required approvals and resolved conversations.
3. Reconfirm base and reviewed head, use a merge commit and track push CI for each merged SHA. Independent PRs can proceed while push CI runs where the project allows it. Reassess remaining tasks if integration fails. Preserve active worktrees and unrelated branches. Report issue state and evidence per PR.

Batch approval alone grants no permission to merge, start subsequent issues, promote, deploy or operate providers.

## Coordinate an authorized skill update

When asked to update running tasks, first identify the delivered skill revision and integration commit. Send the existing conversations the exact commit, changed instructions and requested verification. Ask them to integrate at a stable point, preserve local work and reassess reviews affected by the update. Do not duplicate finished review rounds when the update merely codifies the same protocol.

Verify each task's acknowledgment and actual incorporated revision. Report sent, pending and confirmed states separately. Preserve the original implementation scope and merge authorization. Explicit invocation of this skill alone does not authorize messaging other conversations, publishing skill changes or rewriting another project's history.
