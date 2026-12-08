# Quickstart: Verify application access and administration

Follow the [local setup](../../README.md#local-development) and [repository checks](../../README.md#verification). Use disposable PostgreSQL and fictional guest, ordinary and operator sessions. The [specification](spec.md) owns the access rules and the [contract](contracts/README.md) owns the API.

## Focused scenarios

- Exercise maintenance and minimum versions separately and together. Check valid, missing and stale access responses.
- Compare a guest, an ordinary account and an operator with a single current grant. Verify that an unrelated action stays unavailable.
- Change settings, retry a failed read and confirm that a failed save leaves the draft available for an explicit new save.

## Direct authorization and manual grant lifecycle

Use the existing backend tests to exercise independent grants, revocation during a protected operation and account replacement. Access follows current grants and the current account.

## First-environment rehearsal

With fictional identities, verify ordinary refusal during maintenance, explicit operator bypass and required update for an outdated operator. Restart the disposable backend and confirm that settings persist.

## Atomic settings

Exercise omitted and explicit null fields, separate platform settings and a failed resulting-state check. Verify no partial update and preservation of unaffected fields.

## Shared maintenance admission

Check ordinary requests, permitted operational requests and current-account identification through their actual HTTP boundaries. A failed complete access read must preserve the gate.

## Owner-operation continuity

Check admission before and after maintenance activation. Reuse the acquisition, account, support and subscription owner tests for work already accepted.

## Maintenance notification continuity

Reuse the [notification checks](../011-notifications-delivery/quickstart.md#after-commit-push). Verify current access on old notification taps and the absence of catch-up sends when maintenance ends.

## Native access composition

On a compatible native client, exercise retry, direct navigation, grant withdrawal and combined maintenance and required update. Include enlarged text and a failed optional image.

## Native versions and release boundaries

Check numeric ordering, platform-specific minimums and the platform store action. Actual store availability is verified separately by maintainers.

## Form read recovery

Fail a required read while editing. Verify that Retry only reads and restores the retained draft. A failed save keeps the input for an explicit new attempt.

## Native versions editor

Exercise independent iOS and Android edits, explicit removal and the final Save action with the keyboard open.

## Direct Profile operational navigation

Verify that current grants open the corresponding destinations from Profile and that Back returns to the opener.
