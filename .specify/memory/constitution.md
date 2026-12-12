# Blockout Constitution

## Core Principles

### I. Specification-Led Product Intent

Accepted `specs/<feature>/spec.md` files MUST own observable product intent under
this constitution. Plans and tasks derive from that intent. Code, tests, prototype
experiments and historical proposals are evidence, not permission to change it.
Updating Spec Kit MUST NOT silently reopen accepted product decisions.

### II. Domain Integrity

Each shared functional concept MUST have an owning specification. Consumers MUST
reference its meaning, identities, lifecycle and invariants rather than redefine
them. Technical models and contracts MUST derive from those owners. A feature
directory does not prescribe a service, API or deployment boundary. Changes to
shared meaning MUST be reconciled with affected consumers before implementation.

### III. Design Review

For a material visual or interaction change, a maintainer MUST separately approve
the design direction and the final design before implementation planning. If
planning changes the agreed experience, repeat the affected review before finalizing
the plan. Record the approvals and scope in the plan's Constitution Check.

Public specifications MUST describe the agreed behavior and acceptance criteria.
Maintainers keep detailed design references and review records with their source
material. Native and provider behavior is verified at its actual runtime boundary.

### IV. Contract-First Interfaces And Reproducible Generation

Shared interfaces MUST be agreed before dependent implementation, with one
authoritative source and explicit providers and consumers. Selected HTTP APIs
MUST use OpenAPI-driven server interfaces, transport DTOs and active clients.
Technical planning selects the stack, dialect, source locations and generators
together; this principle selects no framework or service topology.

Authored sources MUST precede reproducible generated projections. Generated code,
build outputs and caches MUST remain outside Git. Contract changes MUST be checked
against the selected generators and affected consumers; schema or document review
alone does not establish runtime compatibility.

### V. Proportionate Simplicity

Assess necessity during planning, implementation and review. Record verification
in the existing review without extra reports, scores or approvals.

- **KISS.** Deliver the smallest useful behavior with supported platform or library
  features and ordinary configuration. Use consistent conventions for comparable
  work. Each layer or representation MUST have a clear responsibility. Preserve
  useful service, transaction, domain and provider boundaries regardless of file count.
- **DRY.** Change shared rules at their source and verify affected consumers
  (principles II and IV). Similar code alone does not justify a shared abstraction.
- **YAGNI.** Custom mechanisms and stronger guarantees MUST meet a concrete need
  today. Hypothetical failures, extra precision, existing code and tests alone
  do not justify them.

Challenge unnecessary complexity before implementation, even in accepted plans
and specifications. Explain the visible effect of the simpler option and obtain
the required owner decision before changing accepted intent.

Preserve agreed timing, security, data integrity, continuity and recovery limits
when defining and implementing tasks. Do not invent roadmap items, availability
commitments, capacity targets, benchmarks or automatic recovery requirements.
Verify changes proportionately. Manual operations are acceptable where they meet
the agreed need.

## Project Constraints

Blockout preserves the accepted behavior and continuity obligations defined by
its specifications and interfaces. Historical implementation choices do not set
new product or architecture requirements.

Secrets, private diagnostics, personal data and nonpublic provider payloads MUST
remain outside public artifacts.

## Spec Kit Integration

Use the installed official `speckit-*` procedures and the official documentation
for that version. Keep managed skills, templates and scripts intact and use the
official upgrade procedure.

Use the documented Living Spec approach for existing features: preserve accepted
intent in the owning specification and keep its derived artifacts consistent.
Routine tool updates are not product amendments. Architecture and technical
rationale belong in the native plan/research artifacts, and implementation work
and completion state belong in `tasks.md` under the official procedures.

GitHub issues hold requests, blockers and acceptance records. Refer to the owning
specification for requirements and to the contribution guide for delivery.

## Governance

This constitution governs specifications, plans, tasks and implementation reviews.
Repository guidance MUST follow it. Amend through the
official `speckit-constitution` procedure with owner authorization, preserving the
ratification date. Use MAJOR for incompatible principle changes, MINOR for new or
materially expanded principles, and PATCH for clarifications. Apply the official
constitution checks and record any justified exception in the owning plan.

**Version**: 9.1.3 | **Ratified**: 2026-08-29 | **Last Amended**: 2026-12-12
