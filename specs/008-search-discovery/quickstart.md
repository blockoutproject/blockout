# Quickstart: validate search and discovery

## Prerequisites

Follow the [repository verification commands](../../README.md#verification). Use synthetic sporting fixtures and the [search specification](spec.md) for expected behavior.

## Contracts and access

Verify the [canonical contracts](contracts/README.md) through the generated consumers. Check public reads, access restrictions, invalid cursors and a retryable engine failure separately from a successful no-match result.

### Local search infrastructure

The optional Compose profile runs OpenSearch locally. Use local Docker, OpenSSL and the [backend environment example](../../apps/backend/.env.example).

```sh
bash infra/opensearch/prepare-local.sh
docker compose --profile search up -d --wait opensearch
```

Load `local/opensearch/backend.env` into the backend's [local application environment](../../README.md#application-processes). The setup script accepts `--renew-tls` for an existing local setup. For an isolated search check, run `npx nx run backend:test` with Docker available.

## Matching, choices and complete browsing

Use fixtures with reordered terms, ambiguous names and multiple pages. Check useful matches, stable continuation and consistent browsing after selection.

### Current options and retained filters

Use distinct team and pool catalogues, an empty list and a published future season. Check newest or All by default. Keep an older selection when a new season arrives. Compare the marker for explicit All, the default and a fresh visit.

Remove a selected season and division during editing. Fail each options read. Keep dismissal and Retry, hiding dependent controls. On success replace only missing choices in applied and draft values. An invalid field offers Back without Retry.

## Projection and privacy

Restrict a previously indexed resource and verify that current access rules win, including during rebuild. Use the repository's `SearchRestorationIntegrationTest` to exercise local rebuilding from PostgreSQL.

## Mobile journey

1. As guest and member, scroll Search, change appearance, jump tabs and cancel a swipe. The field and tabs stay fixed. Examples, pending results and the loaded count scroll. Check the neutral indicator, no root Back or shortcut and no Filters on Clubs. With the relevant permissions, compare the [administrative search headers and filters](../003-shared-quality/quickstart.md#paging-chrome-and-navigation) at the same width, text size and theme.
2. Open Filters while typing. The keyboard closes. Check fitted summary badges and plain choices, including the unrestricted value. Select a division without changing format or gender. Back from another choice preserves edits.
3. Reset and dismiss by Close, Back or supported gesture. Reopen without confirmation. Only Apply commits. Keep a no-match combination and verify independent filters through Clubs and text clearing. Apply Reset and check the [current default](#current-options-and-retained-filters).
4. Cover a choice with [support](contracts/README.md#existing-support-navigation-boundary) and return. Open a result and go back. Preserve position without an extra options request.
5. Under [F13](../003-shared-quality/quickstart.md#profile-forms-and-contextual-sheets), compare short and long lists. Choose the last season, open Division and return. Check focus, wrapping, missing logos, the single check and the action pair on a compact phone with large text.

### Result rows and traversal

Run the [shared row checks](../003-shared-quality/quickstart.md#sporting-rows) for examples and typed results. Filter by season. Teams and pools retain the season. Find a team by club without adding it to the row or accessible name. Include missing divisions, optional cities and an unavailable target. Check keyboard dismissal on drag and on a single tap to open a result. Return, cancel a tab swipe and verify the same list and position.

### Read-failure recovery

Force an initial or full failure, then a next-page-only failure. The first hides the affected heading, rows and Filters while leaving the field and tabs usable. The second keeps the controls and position with Retry at the end. Verify recovery separately from a successful empty result.

### Current session, restriction and support integration

Change session during a pending read. Stale results grant no access. While ordinary access remains valid, general support is available in Profile. A blocking F12 gate removes the visit and prevents every support entry.

### Current examples

Use synthetic examples for ambiguous names, diacritics and independent sporting categories.

## Evidence limits

Local fixtures qualify the tested behavior. Follow the [shared accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) for changed native views.
