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

Start with different season lists for Teams and Pools. Include a published future season, then test an empty season list. Check the newest available default or All when empty. Apply a valid older season, then offer a newer one. Keep the selection and compare the marker with the new default. Recheck explicit All, an explicit choice equal to the default and a fresh visit.

While editing, remove the selected season and division. Fail the options read first in Filters and then in a selector. Keep dismissal available and controls hidden through Retry. Only success replaces missing choices in both applied values and the draft. Preserve unrelated edits. Open Choice with an invalid field and verify that the error offers Back without Retry.

## Projection and privacy

Restrict a previously indexed resource and verify that current access rules win, including during rebuild. Use the repository's `SearchRestorationIntegrationTest` to exercise local rebuilding from PostgreSQL.

## Mobile journey

Run `npx nx run mobile:test` from the workspace root. Extend the existing discovery filter, navigation and recovery tests for the [catalogue cases](#current-options-and-retained-filters), draft and read failures. Use representative native journeys for presentation and interaction. Follow [local setup](../../README.md#local-development) with compatible development clients. When the native module set changes, rebuild with `npx nx run mobile:ios` and `npx nx run mobile:android` before qualifying the result.

1. Open Search as a guest and signed in. Scroll, change appearance, tap a non-adjacent tab and cancel a swipe. Check the solid status area, fixed field and rail, moving heading, selected indicator and initial clearance above rows or feedback. Compare Examples, pending Results and the loaded count. Each heading uses the same type style, with vertically centered text in at least 28 pt on iOS or 28 dp on Android. Enlarge the text on a narrow screen and check for clipping or overlap with the first row. The root has no Back or shared shortcut. Clubs have no Filters. Check the neutral Search indicator with and without Pro. Compare administrative toolbar scrolling and Back separately.
2. Enter text, open Filters with the keyboard visible and check keyboard dismissal. Check open rows and wrapping values. Confirm Close on the right in Filters and Back on the left in a selector. Check the full-row target, one selected row and legible division names with valid, missing and failed logos. Change division without altering format or gender. Back out of another selector. Keep the prior edits and leave the applied marker unchanged.
3. Try Reset followed by Close. Cover system Back and supported interactive dismissal on the relevant devices. Reopen with applied values and no confirmation. Apply a no-match combination and keep it. Switch through Clubs, clear text and verify independent sporting criteria and the accessible active indication. Apply Reset and check the new defaults. Exercise the separate Empty action.
4. Open a result and return to the same valid position. Cover a pending choice with confirmed assistance and return to that choice. Verify the [support boundary](contracts/README.md#existing-support-navigation-boundary) and the absence of an extra options request caused by Back alone.
5. Compare both themes on iOS with and without Liquid Glass and on older and current supported Android versions. Test Reduce Transparency separately where available. With Reduce Motion on and off, open Season from Filters, select the last season, then open Division, go back and reopen Season. Check that each sheet responds and its last choice stays reachable. Verify native feedback, circular icon controls, target sizes, focus, names and states. Distribute these comparisons across representative devices. Include a short list, a long division catalogue and a compact phone with very large text. Confirm natural sheet height, reachable final rows and actions, wrapping and stacked buttons. Record system versions, settings and remaining gaps. Static and JavaScript checks cannot qualify native behavior.

### Result rows and traversal

Follow the [shared row checks](../003-shared-quality/quickstart.md#sporting-rows) for guest and member access. Compare examples and typed results with a season filter. Teams and pools still show their season. Find a team by its club without adding the club to its row or accessible name. Check a pool with no division and clubs with and without a permitted city. Open the exact destination and return with the keyboard dismissed and the valid list context retained. An unavailable target follows ordinary recovery.

Exercise a continuation failure. Keep the loaded results and retry only the failed read.

### Read-failure recovery

Force an initial or full failure, then a next-page-only failure. The first hides the affected heading, rows and Filters while leaving the field and tabs usable. The second keeps the controls and position with Retry at the end. Verify recovery separately from a successful empty result.

### Current session, restriction and support integration

Change session during a pending read. Stale results grant no access. While ordinary access remains valid, general support is available in Profile. A blocking F12 gate removes the visit and prevents every support entry.

### Current examples

Use synthetic examples for ambiguous names, diacritics and independent sporting categories.

## Evidence limits

Local fixtures qualify the tested behavior. Follow the [shared accessibility requirements](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) for changed native views.
