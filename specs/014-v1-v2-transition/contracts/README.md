# Contracts: V1-to-V2 transition

## Legacy mobile access

The canonical source is [legacy-mobile/openapi.yaml](../../../contracts/http/legacy-mobile/openapi.yaml). It is a separate compatibility surface of the existing backend, not another service or an editable copy of the V2 mobile root.

| Property       | Responsibility                                                                                         |
| -------------- | ------------------------------------------------------------------------------------------------------ |
| Semantic owner | F12 owns ordinary admission and maintenance content. F14 owns V1 maintenance and retirement responses. |
| Provider       | The V2 backend at the public host already used by V1.                                                  |
| Consumer       | Already distributed V1 iOS/Android binaries. V2 uses its existing `/application-access` operation.     |
| Operation      | `GET /api/v1/mobile/public/config/app-status`, public and without authentication.                      |

Preserve the historical snake_case JSON properties, flat shape and nullable values. V1 converts response keys to camelCase internally and compares dot-separated version components numerically. While the dedicated V1 maintenance setting is enabled, return `maintenance: true` with the stored F12 message and optional image. The setting is independent of ordinary V2 admission. When the setting is off, return `maintenance: false` so V1 can show its update action. Thresholds and existing store URLs come from deployment configuration in both cases. At retirement, the thresholds identify the first available V2 releases and remain independent of later F12 changes. Both modes expose the same public read and exclude diagnostics, write routes and new administration operations.

The response uses `Cache-Control: no-store`. Missing required configuration uses the shared `ServiceUnavailable` response. This does not guarantee a blocking screen in V1: without available configuration, its maintenance and update guards are false; after a later read failure, retained configuration may still determine the displayed state. Reusing the backend's error profile cannot add V2 unavailable handling to installed binaries. State this accepted limit without a per-runtime network/configuration-history campaign. Verify a valid response before cutover; effective retirement requires independent real evidence that old business APIs and delayed writers remain stopped even when status retrieval fails. Unspecified infrastructure failures are not a promise of a particular JSON body.

## Generation and compatibility

Use the [shared generation pipeline](../../003-shared-quality/contracts/README.md#source-composition-and-generated-outputs) for Spring server interfaces and DTOs, with its ordinary JSON property mappings. The root is deliberately small enough to keep its one operation and one schema together. No new assembler, case-conversion adapter or template fork is needed.

V1 consumers cannot be regenerated after distribution. Generate only the new provider boundary. Reuse controlled MVC/F12 integration tests for the historical flat JSON, required nulls, temporary maintenance with stored content, `maintenance: false` at retirement, `no-store`, fixed thresholds/listings and HTTP refusals; reuse existing numeric-comparison tests at their exercised V2 client boundary. These tests do not execute V1's distributed algorithm. Retain one meaningful real compatible-response, update-action and correct existing-store opening observation per supported installed V1 binary, using the [legacy qualification guide](../quickstart.md#legacy-status-qualification). This proves neither actual V2 download availability nor old-writer retirement. Current V2 mobile/ingestion roots and generated clients are unchanged by this compatibility operation. Keep the old prefix exactly; it is not a new API-versioning convention for V2.

## Other continuity interfaces

| Interface                                      | Existing owner and reuse                                                                                    | Transition implication                                                                                                                                                 |
| ---------------------------------------------- | ----------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Auth0 authentication and profile establishment | [F05](../../005-accounts-identity/contracts/README.md)                                                      | Preserve principals/links, clear local old credentials once, then establish a new business UUID. Remove the V1 default-role dependency; add no V2 substitute endpoint. |
| Purchases and restoration                      | [F09](../../006-pro-subscriptions/contracts/README.md)                                                      | Preserve project/products/entitlement. Native pricing and explicit restoration use existing provider interfaces; no migration API or automatic aliasing.               |
| Club images and sporting reconstruction        | [F02](../../002-sporting-data/contracts/README.md), [F01](../../001-source-acquisition/contracts/README.md) | Reuse current data ownership, native identities and accepted operations. Private preservation is not an application upload/download API.                               |
| Current user notifications                     | [F07](../../011-notifications-delivery/contracts/README.md)                                                 | Register V2 destinations normally, import neither old inbox nor sends, and retain ordinary current-account authorization.                                              |
| Store/release configuration                    | [F13](../../003-shared-quality/plan.md)                                                                     | Use ordinary provider consoles/EAS and manual release controls. No transition endpoint, release orchestrator or store-polling API.                                     |

All provider configuration remains future authorized work. Documentation and OpenAPI validation establish neither signed-upgrade compatibility nor current user entitlement recovery.
