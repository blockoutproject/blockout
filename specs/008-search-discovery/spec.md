# Feature Specification: Search and discovery

**Feature Branch**: `docs/search-controls`

**Created**: 2026-09-19

**Status**: Draft

**Input**: F04, [Search and discovery](../../README.md#specifications). Guests and members can find teams, pools and clubs, refine their search and return to the same results. [F02](../002-sporting-data/spec.md) owns sporting identities and visibility, [F03](../007-sporting-consultation/spec.md) owns destinations and [F13](../003-shared-quality/spec.md) owns shared controls, navigation and feedback.

## User Scenarios & Testing

The approved Entity Card pattern covers result rows. The team card uses its supporting identity for the club name and its disclosure for the team destination. Native qualification requires runtime evidence.

The [F13 feedback rules](../003-shared-quality/spec.md#functional-requirements) apply to every Search state and its design references. FR-022 and FR-024 distinguish loading, empty results, failed initial or full reads and failed continuation. Existing F13 prototype and separate Figma approvals retain their scoped initial/full-reread card convention. The next-page-only footer restoration uses the bounded [F13 plan exception](../003-shared-quality/plan.md#constitution-check); other material deviations follow the constitution’s affected-scope gates.

Search offers no refresh gesture or button. Reads follow the current criteria and ordinary recovery under F13 FR-031. A new search cannot display results from another context. Reads never repeat a write or reopen a sporting page.

The actors are the visitor and the signed-in person, with or without Pro. All have public search access. F04 grants no editing permission. FR, A and SC identifiers are local to this specification. Scenarios describe expected V2 behavior without attesting to implementation or tests already performed.

### User Story 1 — Discover resources without entering text (Priority: P2)

As a visitor, I want to discover useful examples without an account or prior input.

**Why this priority**: Examples help exploration after reliable named search is available; they are not a complete catalogue or a prerequisite for finding a known resource.

**Independent Test**: Open each tab, return from a resource page, change a filter then reset search.

**Acceptance Scenarios**:

1. **A01** — **Given** a visitor or a free person, Pro person or person with unknown entitlements, **when** search opens, **then** the Teams, Pools and Clubs tabs are accessible without mandatory sign-in or purchase; unknown entitlements do not block public search. (FR-001, FR-028)
2. **A02** — **Given** an empty field, including whitespace-only input, including with chosen filters, **when** a tab is viewed, **then** a limited selection is explicitly presented as examples, without a total or claim of completeness; teams and pools respect the chosen season, with the newest available season preselected. (FR-002, FR-006, FR-012)
3. **A03** — **Given** already presented viewable examples, **when** a resource page is opened then left or another tab is visited, **then** the same valid context may reuse its cached examples; a successful current read may replace their identities and order as data changes. Selection remains deterministic on unchanged data, without a profile or geolocation. Current server reads remove ineligible resources. (FR-003, FR-020)
4. **A04** — **Given** empty-text examples, **when** filters change, **then** examples remain limited and respect those filters. Entering text opens exhaustive paginated search; clearing it returns to filtered examples. Explicitly reselecting the default season creates no different mode. (FR-002–FR-005)

### User Story 2 — Find a resource by its names and context (Priority: P1)

As a user, I want to find a resource despite input variations, without confusing similar identities.

**Why this priority**: Tolerant search must remain faithful to sporting context and identities.

**Independent Test**: Search names, cities, classifications, aliases and words distributed across fields on a set of known resources.

**Acceptance Scenarios**:

1. **A05** — **Given** a club named “Étoile Volley” in Lyon, **when** “etoile”, “ÉTOILE” or “etoile” is searched, **then** the club remains findable; “éto” allows word-prefix searching. Whitespace alone constitutes an empty field. (FR-006, FR-007)
2. **A06** — **Given** teams and pools with the known fields provided by F04, **when** each field is searched separately, **then** full or short name, club, club city, division, format and gender find the relevant teams; full or short name, division, league, format and gender find the relevant pools. Known division abbreviations find resources in their applicable division, without changing identity or ignoring any other term. Name and city find clubs. After city correction under F02, search and distinguishing information use the effective city; intentional absence removes this field without hiding the club or its teams. The replaced raw city no longer remains a locality-matching criterion. A return to the source follows the currently authorized value and F13 propagation. (FR-006, FR-021, FR-026) For a professional team without a club, its available name and division remain searchable, while no club or club-city match is invented. Attaching a verified club preserves the team identity and supplies its eligible fields.
3. **A07** — **Given** an “Eagles” team attached to a club in Lyon and another Eagles team in another city, **when** “Eagles Lyon” is searched, **then** terms may match different fields of the same resource; the word Eagles alone does not satisfy the whole search. (FR-008)
4. **A08** — **Given** a direct match for text and a resource with a similar name, **when** a small typo is entered, such as “Volly” for “Volley”, **then** the approximate match remains findable with relevance favoring direct matches. The wrong season, division, format or gender excludes the resource even if its name is similar. No unrelated result is added to fill the list. (FR-009, FR-011, FR-017)
5. **A09** — **Given** a customized public name, its current source name and a verified alias bounded by F02, **when** each name is searched in its valid context, **then** the same identity is found once under its public name. Two resources with identical names remain two results; neither similarity nor accent tolerance merges their identities. (FR-010, FR-019)
6. **A10** — **Given** a customization or alias changed under F02, **when** search is viewed or refreshed after propagation under F13, **then** current names and still-applicable aliases are used, without arbitrary name history or aliases inferred from similarity. (FR-010, FR-026)

### User Story 3 — Choose my filters and retain my context (Priority: P1)

As a user, I want to explore a season or classification without losing my choices when changing tabs.

**Why this priority**: Seasonal teams must remain distinguishable and valid filter choices must be retained.

**Independent Test**: Enter text on Teams, open Filters with the keyboard visible and try all four selectors. Compare closing after Reset with applying it. Switch tabs by tap and swipe, return from a detail page and repeat after a failed and a successful catalogue read.

**Acceptance Scenarios**:

1. **A11** — **Given** several viewable seasons, including an already published future one, **when** Teams or Pools opens without a retained selection, **then** the newest available season is preselected for that resource type, including a published future season. Old seasons and “All seasons” remain selectable; no fixed-year calendar limits them. (FR-012)
2. **A12** — **Given** viewable resources from several classifications and seasons, **when** season, division, format and gender are combined, with or without text, **then** each result satisfies all chosen filters. Unselected values do not restrict results; a combination without matches produces a true empty state without automatically removing a filter. (FR-011, FR-013, FR-023)
3. **A13** — **Given** shared text and different applied filters on Teams and Pools, **when** the person taps or swipes from Teams to Pools to Clubs and back, **then** the text stays visible. Each sporting tab shows whether its applied filters differ from its own defaults. Clubs offers no Filters action and ignores both sets of choices. Returning to an unchanged search restores its position. A text change affects only tabs whose effective criteria change. Each affected inactive tab shows its F13 preview on entry until selection settles. (FR-005, FR-011, FR-014, FR-025)
4. **A14** — **Given** a result opened from a list browsed further down, **when** the person returns to search, **then** tab, text, filters and position are retained while the context remains valid. A restriction arising during viewing takes precedence over restoration. (FR-015, FR-020)
5. **A15** — **Given** an open panel or selector with pending edits, **when** the catalogue read fails, **then** the error hides dependent controls. Retry keeps the pending choices. The person can still leave the selector or dismiss Filters. Only a successful read can remove an unavailable division or replace a season that is no longer offered with the default. Other valid choices survive. (FR-012, FR-016, FR-024, FR-031)
6. **A16** — **Given** an old season still viewable or a club without a visible team, **when** an appropriate search is performed, **then** the completed season remains accessible and the club remains findable; a team without visible participation is absent in accordance with F02. (FR-012, FR-020)
7. **A30** — **Given** text and a visible keyboard on Teams or Pools, **when** the person opens Filters, **then** the keyboard closes and the text stays intact. The panel shows that tab’s applied choices. Division lists names, available logos and the current selection. Choosing a division returns to the panel without changing Format or Gender. Returning from Format without choosing keeps the pending division. The results and filter indication stay unchanged. (FR-011, FR-013, FR-031)
8. **A31** — **Given** applied filters on both sporting tabs, **when** the person resets the Teams panel and dismisses it, **then** it closes without confirmation. Reopening shows the previous Teams choices. Reset followed by Apply restores the Teams defaults and clears its active indication. The shared text and Pools filters stay intact in both cases. (FR-005, FR-011, FR-012, FR-031)

### User Story 4 — Browse all results and open the correct resource page (Priority: P1)

As a user, I want to reach all matches and identify the correct resource before opening it.

**Why this priority**: A silent cap prevents existing resources from being found.

**Independent Test**: Exhaust unchanged sets of 47 and more than 10,000 eligible identities through the real search integration. On native clients, browse representative pages, open the exact namesake and return to the valid Search context and position. Destination refusals retain their F03 qualification.

**Acceptance Scenarios**:

1. **A17** — **Given** searches containing 47 and more than 10,000 viewable matches on unchanged data, **when** each set is browsed to the end, **then** every eligible identity is accessible exactly once, without a silent total cap. Exhaustive integration traversal and bounded native pagination establish their respective boundaries. Additional loading and the actual end are distinguished by loading/continuation availability, without a “Fin des résultats” message; the loaded count is never presented as the total. (FR-018, FR-019, FR-022)
2. **A18** — **Given** textual results with filters, **when** browsed, **then** search relevance favors direct matches without an absolute ordering guarantee against all fuzzy matches. With empty text, only filtered examples appear. (FR-002, FR-017)
3. **A19** — **Given** identical names and partially populated resources, **when** their results are presented, **then** public name and available context distinguish them: club city, team or pool season and classification, club or league where useful. Absence of a logo or secondary detail neither fabricates a value nor alone hides the resource. A team result offers one link to its exact team, with the club name as context when useful. Team, Pool and Club cards keep a single surface under their titles and badges, using the applicable artwork and fallback under F13 FR-033. (FR-021, FR-027)
4. **A20** — **Given** a selected identity that becomes hidden before opening, **when** the destination opens, **then** F03 removes refused content without redirecting to a similar resource. Established hiding remains distinct from network failure in retained-state and navigation decisions; the failed required-read scope uses F13’s shared opaque Error presentation. (FR-020, FR-027)
5. **A21** — **Given** a source-hidden pool, inactive division or hidden team, then an authorized reappearance, **when** search is viewed or refreshed, **then** no text, alias, old season or retained result bypasses known hiding. Reappearance reuses the F02 identity and does not lift other restrictions. (FR-020, FR-026)
6. **A22** — **Given** a name or visibility change during the journey, **when** the list is refreshed, **then** applicable context is retained and results recomposed without duplicates or lasting omissions; exact position is not guaranteed if ordering has changed. No batch from old state is added to the new list. (FR-019, FR-025, FR-026)

### User Story 5 — Understand errors and retry search (Priority: P1)

As a user, I want to distinguish an empty search from a failure and retry without losing my applicable search context.

**Why this priority**: An error turned into an empty list gives false information about the catalog.

**Independent Test**: Cause initial, partial and retry failures, receive late responses and verify shared rules.

**Acceptance Scenarios**:

1. **A23** — **Given** a complete successful search without matches and then a failed search without usable data, **when** their states are presented, **then** the former announces no results for the current criteria; the latter announces unavailability with retry. No loading waits indefinitely and no internal diagnostic is exposed. (FR-023, FR-024)
2. **A24** — **Given** results already displayed, **when** only the next page fails, **then** rows, position, heading, loaded count and applicable Filters action remain available. Retrying at the end of the list requests only the failed page. A repeated failure keeps the list in place. Success adds the new results without duplicates. If the initial or full read fails instead, the failed tab loses its heading, results, count and Filters action. The field, tabs and unrelated controls remain usable. Switching tabs during retry preserves its progress or outcome. Neither failure proves the list is empty or complete. (FR-014, FR-022, FR-024)
3. **A25** — **Given** an interrupted search or incomplete result, even without returned items, **when** its state is presented, **then** its partial or unavailable nature is explicit; neither an exhaustive total, an actual end nor certain absence of matches is asserted. (FR-022, FR-023)
4. **A26** — **Given** several successive texts, filters or tabs, **when** responses arrive out of order, **then** only the response corresponding to the current context controls the list; data from another search is not presented as its results. (FR-025)
5. **A27** — **Given** newly accepted sporting data or a public-name correction, **when** a new viewing or refresh occurs, **then** accepted changes become visible through the normal refresh/indexing flow, accepting indexing delay without a user-facing lag diagnostic or a global propagation deadline; no continuous screen refresh is imposed. F13 accessibility, error and authorization rules also apply to search. (FR-026, FR-030)
6. **A28** — **Given** a guest or person whose entitlements change, **when** filters are used then a resource page opened, **then** filtering, scrolling, refreshing and returning do not trigger an interstitial; sporting opening follows the shared F11 counter and does not remain blocked by an advertising failure. An account change reuses no private information from the old account. (FR-028)
7. **A29** — **Given** an error, active filter or result with an identical name, **when** the journey is used with applicable accessibility aids, **then** F13 requirements apply to labels, selections, states and retry actions without relying solely on color. A confirmed screen report identifies Search even when the selected tab fails. Returning preserves the query, applied filters and any open filter draft. (FR-029, FR-030)

### Edge Cases

- Reselecting the already applied default season leaves the filter indication unchanged. If a newer season becomes available, a still-valid earlier selection stays applied and now differs from the default.
- Empty text retains examples under every chosen filter; no empty combination justifies silent broadening.
- Offer only available seasons. If no season is available, use All seasons; never invent a year. Failed retrieval preserves previously known choices rather than treating them as an empty catalogue.
- Current server restrictions take precedence over cached examples, position restoration and retention after error.
- Tolerant search may find several identities; it does not reconcile sporting data or make identical names disappear.

## Requirements

### Functional Requirements

#### Access and discovery

- **FR-001**: Search MUST offer Teams, Pools and Clubs to visitors and signed-in people, without requiring an account or Pro. No other searchable resource type or editing right is introduced.
- **FR-002**: Empty or whitespace-only text MUST show a limited selection explicitly identified as examples, including after filter changes. Examples respect the active filters, with the newest available season preselected for teams/pools under FR-012. No completeness or exhaustive-total promise applies to examples. The scrolling results content uses one compact, text-only heading row for Examples, Results and the applicable loaded count. The row keeps the shared minimum height and equal space above and below the text, without extra outer margins.
- **FR-003**: Examples MUST be deterministic on unchanged data and non-personalized, without added geolocation. Returning to the same valid context MAY reuse cached examples; a successful current read MAY replace their selection and order as data changes, including within the same visit. Every current read MUST respect the active filters and F02 viewability. No exact identity/order freeze or permanently exhausted selection is required; examples remain bounded and make no completeness claim.
- **FR-004**: Nonempty text MUST open exhaustive paginated results matching the active filters. Filter changes alone with empty text keep examples. Selecting the same season explicitly has the same meaning as its preselection; no implicit/explicit filter-state distinction is retained.
- **FR-005**: Shared text MUST remain visible and editable across tab states. The field MUST enforce one limit of 200 Unicode characters, with no separate analyzed-token limit, visible counter or limit hint. The “Effacer la recherche” cross in a populated field MUST clear only the shared text and return to examples with the applied filters. Where offered, “Effacer les critères” in the empty state clears the text and restores only the current tab’s filter defaults.

#### Matching and identities

- **FR-006**: Search MUST cover club name and city; team full and short names, club, club city, division, format and gender; pool full and short names, division, league, format and gender. Known division abbreviations (such as N2, N3, prenat, prereg, reg and dep) MUST apply only to the relevant divisions; they are neither identity aliases nor global replacements. Absent fields are not invented. The city used to search for and distinguish a club or its teams MUST be the effective authorized value under F02 FR-049, after correction, intentional absence or return to the source. A replaced, intentionally absent or restricted source city MUST NOT serve as fallback; name and alias rules remain distinct. Professional teams without a club MUST remain searchable by available F02 fields. Club and club-city terms remain absent, without guessed values. A verified technical club association supplies those fields under ordinary projection freshness without replacing team identity.
- **FR-007**: Case, accents and excess whitespace MUST NOT prevent a textual match. Word prefixes MUST be searchable. Whitespace-only text is equivalent to absent text.
- **FR-008**: Input with multiple terms MUST account for all terms, which may match several fields of the same resource. A match on only one term does not suffice to ignore the others.
- **FR-009**: Search MUST tolerate small typos in recognizable names without inserting unrelated matches or relaxing filters. Search relevance favors direct matches without requiring every direct match to precede every approximate one. This tolerance creates neither aliases nor identities. Prefix matching and whole-word typo tolerance are supported without guaranteeing every combination of misspelled fragments and abbreviations. For example, “eag ly” can find Eagles/Lyon and “Volly Lyon” can tolerate the name typo; “Volly ly” is not guaranteed. Exact filters remain mandatory in every case.
- **FR-010**: Public names, current source names and verified aliases applicable under F02 MUST allow the same resource to be found under its current public name. Aliases remain bounded by their F02 context. No arbitrary name history, assumed alias or similarity-based merging is added.

#### Filters, seasons and context

- **FR-011**: Teams and Pools MUST each offer Season, Division, Format and Gender. Each accepts a single choice. All four criteria combine with each other and the shared text. The defaults are the season defined by FR-012 and no restriction on the other three criteria. Clubs MUST neither offer nor apply these filters. The Filters action MUST indicate visually and through its accessible state whether any applied choice differs from that tab’s current defaults. Text and pending choices MUST NOT affect this indication.
- **FR-012**: Seasons MUST come from viewable data for the relevant resource type, without a fixed-year list. Without a retained selection, select the newest available season by F02 sporting start year, including a published future season. If none is offered, select All seasons. Preserve a valid choice during the visit even when a newer season appears; a new visit or reset recalculates the default. Past seasons and All seasons remain accessible. No date-based current-season calculation, unavailable option or dedicated warning is required.
- **FR-013**: For each available active division, the selector MUST show its name, its logo when available and its selection state. [F13 FR-033](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) governs missing or unusable logos. Format and Gender MUST remain independent choices using F02 classifications. Selecting a division MUST NOT change either value. A combination without matches MUST NOT change any choice.
- **FR-014**: The [fixed Search header](../003-shared-quality/spec.md#functional-requirements) MUST show the shared field first, with Filters beside it when available, and Teams, Pools and Clubs on the row below. The Search root MUST omit Back, support and announcement buttons. The heading and applicable loaded count scroll with the list. Tapping or swiping between tabs MUST preserve the text and each sporting tab’s applied filters, including through Clubs. Editing or clearing the text MUST preserve both sets of applied filters and replace only results whose effective criteria change. F13 FR-039 governs previews, settled selection and retained positions.
- **FR-015**: Returning from a resource page MUST restore tab, text, filters, results and position where they remain valid. Examples follow FR-003's ordinary cache/current-read policy. Data changes may require recomposition; they do not guarantee the exact position in a changed order.
- **FR-016**: The catalogue MUST offer only available seasons and active divisions. A failed read cannot invalidate a choice. For both applied filters and the draft, replace a previously selected season that is no longer available with the FR-012 default and clear an unavailable division. Preserve other valid choices, including an explicit “All seasons”. Show the resulting values without a separate warning. If a catalogue read fails in Filters or a selector, the shared Error Card MUST hide dependent controls and allow dismissal. Retry MUST keep the card and the draft until a successful read restores the controls. Invalid selector parameters allow closing the error without offering a retry.
- **FR-031**: Opening Filters MUST dismiss the keyboard, preserve the text and start a draft from the current tab’s applied choices. When the catalogue is available, all four selectors MUST be reachable. Choosing an option updates the draft and returns to the panel. Leaving a selector without choosing keeps all pending edits. “Réinitialiser” restores the default season and clears the other three choices in the draft. Only “Appliquer” commits the draft to that tab. Dismissing Filters by any supported means MUST discard pending edits, including a reset, without confirmation. Reopening shows the applied choices subject to FR-016.

#### Ordering, completeness and presentation

- **FR-017**: Textual results MUST use search relevance favoring direct matches with stable tie-breaking on unchanged data. No absolute direct-before-approximate ordering is imposed. Empty text yields filtered examples, not an exhaustive alphabetical query.
- **FR-018**: For nonempty-text searches, all viewable matches MUST be progressively accessible through automatic infinite-list pagination under F13, without a functional cap of twenty or another silent total cap. Empty-text examples remain a limited selection respecting the filters; their count and the page size do not define a maximum number of search results.
- **FR-019**: A resource MUST appear once per search, even if several fields or aliases match. Distinct identities remain distinct. On unchanged data, complete browsing MUST NOT duplicate or omit results; after changes, refresh MUST allow consistent browsing without lasting omission.
- **FR-020**: Current server reads of examples, filters and results MUST respect F02 viewability, including source hiding, inactive divisions, withdrawals and reappearances. A club without a visible team remains viewable, unlike a team without visible participation. A refused detail removes its own sensitive content; benign previously fetched search cards may remain until their collection is refreshed, without a transitive client restriction graph. Reappearance lifts no other reason and reuses the same identity.
- **FR-021**: Each result MUST present its public name and useful available distinguishing context: club city; team and pool season, division, format and gender, club or league where useful. Result cards share the [F13 FR-033 artwork and fallback](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity) across their full surface. Unknown logos and details remain absent or explicitly unavailable, without invented values or resource exclusion for that reason alone.
- **FR-022**: Initial loading, automatic additional loading, failure and actual end MUST remain understandable under [F13](../003-shared-quality/spec.md#functional-requirements). While another page loads, the existing rows stay visible with progress at the end of the list. FR-024 governs retry. No exact total is required; a loaded count MUST NOT be presented as a total. Internal candidate batches MUST NOT require repeated user continuation through empty pages. Return available results or an established end; if bounded processing cannot establish either, use ordinary retryable failure. An interrupted or failed batch MUST NOT produce a false end. These read states apply to all three resource tabs; example rereads use the same scoped card without pagination. Established exhaustion removes continuation without an end-of-results message.

#### Recovery, navigation and shared rules

- **FR-023**: No results MUST denote a successful search with no eligible matches in the evaluated index for the current criteria. Ordinary indexing delay is accepted; no global completeness/freshness certification is implied. A failed or incomplete evaluation MUST NOT be presented as a successful empty search.
- **FR-024**: An initial or full results failure MUST replace only the affected tab’s rows, heading, count and applicable Filters action with the [F13 Error Card](../003-shared-quality/spec.md#functional-requirements). Keep the field and tabs usable. Retain the criteria, authorized pages and continuation position for recovery. Retry stays on the same card with progress only during the actual attempt. A failed next page MUST keep the list, position and controls available, even if no retained row is currently visible. Show the compact error and Retry at the end of the list. Retry resumes only that page with progress there. Repeated failure keeps the list in place and success appends results without duplicates. Returning to the tab reflects the current attempt or its outcome. A suspended read shows no active loader. Unrelated background work shows no retry progress. Indexing delay alone creates no warning or refresh requirement. Expose no internal diagnostic.
- **FR-025**: Deferred responses MUST be tied to the relevant text, tab and filters. An obsolete response MUST NOT replace current context, mix two searches or add an old batch to a refreshed list.
- **FR-026**: Accepted sporting changes MUST become searchable through normal indexing. A small propagation delay is accepted without an index-lag status, warning or mandatory refresh. New reads MUST apply current F02 visibility and prevent obsolete restricted matching values from granting a result. Ordinary refresh starts a new search. No F04-specific propagation deadline or continuous screen refresh is added.
- **FR-027**: A result MUST open the F03 resource page for its identity. A team result MUST offer a single link to its F03 team page. Its associated club name appears as supporting text when useful under FR-021. A target that became unavailable MUST remove refused content without similarity-based redirection. F03 distinguishes established unavailability from network failure for retained-state/navigation decisions and uses F13’s shared opaque Error presentation in the failed required scope. No separate public permission message or error variant is added. Returning to search preserves applicable context. F13 owns main-navigation visibility on Search and sporting details, and ordinary Back history.
- **FR-028**: F05/F09/F11 MUST govern accounts, entitlements and advertising: public search independent of Pro, isolation of any private information on account change, no interstitial triggered by filtering, scrolling, refreshing or returning. Opening a sporting resource page follows the shared F11 counter and does not remain blocked by an advertising failure.
- **FR-029**: A confirmed [screen report](../012-reports-feature-suggestions/spec.md#access-request-type-and-context) MUST identify Search without transferring query text, selected tab, applied or pending filters or raw errors. Returning MUST preserve the search visit under FR-015 and any open draft under FR-031. F04 MUST NOT add personalization, geolocation, publication of input, analytics tracking or implicit collection. F11 governs privacy and minimization.
- **FR-030**: F13 accessibility, understandable errors, current authorised data and safe diagnostics MUST apply to search. Tabs, filters, distinguishing information, loading and retry states MUST expose understandable accessible names, roles and states, without relying on colour alone. Qualification scope follows [F13 FR-030](../003-shared-quality/spec.md#platforms-accessibility-and-bounded-continuity). No performance or capacity qualification is added.

### Key Entities

- **Searchable resource**: An existing Club, Team or Pool under F02, with a stable identity, applicable names, context and viewability.
- **Search context**: The selected tab, shared text and applied filters determine which examples or results appear.
- **Filter draft**: Temporary choices for the sporting tab where the person opened Filters. They do not affect results until applied.
- **Examples**: A bounded, non-personalized selection of currently viewable resources, deterministic on unchanged data; a current read may replace a cached selection. It does not represent a total.
- **Results**: Ordered matches for a context, with ordinary loading, progress and failure states; their loaded quantity is not their total.
- **Visit**: The search journey retained across tab changes and navigation to and from resource pages. Persistence between launches is not required.

## Success Criteria

### Measurable Outcomes

- **SC-001**: All three tabs are usable in every A01 access state; no account or purchase is needed to search. (FR-001, FR-028)
- **SC-002**: A02–A04 distinguish empty-text filtered examples from nonempty-text exhaustive paginated search. Same-valued implicit and explicit filters behave identically. (FR-002–FR-005, FR-012)
- **SC-003**: A05–A10 preserve identities, strict filters and typo tolerance; search relevance favors direct matches without an absolute positional guarantee. (FR-006–FR-011, FR-017)
- **SC-004**: In A11–A16 and A30–A31, both sporting tabs expose all four selectors when choices are available. Leaving a selector preserves earlier edits. Dismissing Filters changes no applied value. Apply affects only the originating tab. The Filters button shows an active state exactly when an applied choice differs from that tab’s defaults. Valid choices survive catalogue recovery and an unchanged search retains its position. (FR-011–FR-016, FR-020, FR-031)
- **SC-005**: A17’s stable sets of 47 and more than 10,000 eligible identities are traversed exactly once through real search integration; A18–A22 cover ordering, identical names, restrictions and reread without a false total. Bounded iOS/Android cases verify pagination, failed-cursor footer Retry, exact namesake opening and return to valid context/position independently of exhaustive traversal. F03 destination-refusal and F11 provider outcomes retain their own qualification. (FR-017–FR-022, FR-025–FR-027)
- **SC-006**: In every A23–A26 case, initial/reread/continuation failures in every tab and examples remain distinct from actual absence; initial/full-reread failed content and tab-only controls stay masked through same-card Retry, while next-page error and footer Retry retain the list, controls and position; no old result replaces the current search and retries preserve still-valid context. (FR-022–FR-025)
- **SC-007**: Qualification of A27–A29 journeys satisfies shared F13 objectives, F11 advertising rules and F05/F09 isolation, including a confirmed screen report and return from a failed tab with zero query or filter values transferred. (FR-026, FR-028–FR-030)

## Assumptions

- Available data is data publishable under F02; F04 neither retrieves nor recreates a missing identity or season. V1 recovery belongs to F14.
- The four sporting filters each allow one choice; absence means all authorized values. Without a retained selection, the newest available season is preselected for the resource type, following FR-012.
- A valid applied selection survives the arrival of a newer season. Reset in the panel uses the latest available default for the draft.
- Refresh preserves discovery or search mode and valid choices. Catalog changes may alter result order or count: no permanently frozen snapshot is promised.
- Search tolerance does not change F02 identity rules, where accents and digits may be significant. Technical relevance tuning will need to satisfy the scenarios, without selecting an engine, score or comparison distance in this specification.
- Batch size, visual example count and tie-breaking details do not constitute new business choices; the approved design defines their accessible presentation, and the technical plan selects the implementation. No mandatory total, new searchable resource or search history is added.
- The accepted functional and design baselines are routed by [design inputs](../../AGENTS.md#development). The [technical plan](plan.md) preserves that design scope; [tasks](tasks.md) and [quickstart](quickstart.md) retain qualification scope and evidence boundaries.

## Evidence and traceability

### V1 sources

Search retains its three resource types, four filters, shared text, sporting navigation and reporting. FR-002–FR-026 define examples, complete browsing, errors, available seasons and matching; historical page sizes, hard-coded years, index weights, delays and swallowed failures impose no V2 obligation. [F14](../014-v1-v2-transition/spec.md#v1-evidence) owns transition limits, while [F05](../005-accounts-identity/spec.md) and [F09](../006-pro-subscriptions/spec.md) own identity and entitlement continuity. Search adds no account reconciliation or paid benefit.

### Inventory and decision coverage

| Coverage                                                    | F04 requirements             | Scenarios        |
| ----------------------------------------------------------- | ---------------------------- | ---------------- |
| access, examples and transition to search                   | FR-001–FR-005, FR-028        | A01–A04, A28     |
| fields, tolerance, names and identities                     | FR-006–FR-010, FR-019        | A05–A10          |
| filters, seasons and context                                | FR-011–FR-016, FR-031        | A11–A16, A30–A31 |
| ordering, completeness, counting, errors and retry          | FR-017–FR-019, FR-022–FR-025 | A17–A18, A22–A26 |
| F02 / F03: visibility, history, presentation and navigation | FR-020–FR-021, FR-027        | A16, A19–A22     |
| F05 / F09 / F10 / F11 / F13: shared rules                   | FR-026, FR-028–FR-030        | A27–A29          |

<a id="cross-perimeter-dependencies"></a>

### Cross-feature dependencies

| Owning scope                                                                                               | Agreement with F04                                                                                                                                                                                                                                              |
| ---------------------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| [F01](../001-source-acquisition/spec.md) / [F02](../002-sporting-data/spec.md)                             | Acquisition and sporting truth, names, verified aliases, seasons, classification, identity and visibility. F04 consumes them without equating history with inactivity.                                                                                          |
| [F03](../007-sporting-consultation/spec.md)                                                                | Resource-page destinations and unavailability; F04 does not search matches or redefine their calendars or schedules.                                                                                                                                            |
| [F05](../005-accounts-identity/spec.md) / F06                                                              | Guest access, sessions and isolation; F06 owns follows, without discovery personalization added here.                                                                                                                                                           |
| [F09](../006-pro-subscriptions/spec.md) / [F11](../004-advertising-privacy-legal/spec.md)                  | Entitlements, advertising counter, privacy and minimization; no paid search or new collection.                                                                                                                                                                  |
| [F10](../012-reports-feature-suggestions/spec.md) / [F12](../013-administration-app-configuration/spec.md) | Contextual reporting and administration permissions, without a new editor or implicit authorization.                                                                                                                                                            |
| [F13](../003-shared-quality/spec.md)                                                                       | Freshness, accessibility, authorization and diagnostics, without performance, capacity or monthly availability targets.                                                                                                                                         |
| [F14](../014-v1-v2-transition/spec.md) / consistency / design                                              | Data recovery, global consistency and visual design. Design coverage includes examples/search, active filters and available choices, identical names, successive loads, partial lists and accessible retry. No Figma screen is declared validated by this spec. |
