import { useQueryClient } from "@tanstack/react-query";
import type { AccountPermissionsResponse } from "../../../../.generated/schemas/index.zod";
import {
  currentAccountFor,
  useAccountAvailability,
} from "@/features/accounts/current-account";
import { ApiError } from "@/shared/api/api-fetch";
import { canReadDivisions } from "../division-catalog-access";

/**
 * Derives presentation from F05's current generated account, never from credentials or a second cache.
 * Matching grants survive technical reread failure; actual account refusal still withdraws them.
 */
export function useAdministrationCapabilities() {
  const { session, account, usable } = useAccountAvailability();
  const client = useQueryClient();
  const permissions = usable ? account.data?.permissions : undefined;
  const hasCommands =
    permissions?.manageMaintenance === true ||
    permissions?.manageApplicationVersions === true ||
    permissions?.manageCollection === true ||
    canReadDivisions(permissions);

  /** Operational reads use the original principal independently of the ordinary maintenance choice. */
  async function request(signal?: AbortSignal) {
    const credentials = await session.getCredentials();
    return {
      signal,
      headers: { Authorization: `Bearer ${credentials.accessToken}` },
    };
  }

  function hasCurrentGrant(grant: keyof AccountPermissionsResponse) {
    return (
      currentAccountFor(client, session.accountId)?.permissions[grant] === true
    );
  }

  /** A replacement account may have the same grant while credentials are being retrieved. */
  async function command(grant: keyof AccountPermissionsResponse) {
    const options = await request();
    if (!hasCurrentGrant(grant)) {
      throw new ApiError("cancelled");
    }
    return options;
  }

  return {
    permissions,
    hasCommands,
    account,
    session,
    sessionStatus: session.status,
    request,
    command,
    hasCurrentGrant,
  };
}

/**
 * These writes return a representation and send no AbortSignal. Only a response or
 * a transport failure can require reconciliation. A lost response still counts,
 * while credential failure or a withdrawn command leaves the reads alone.
 */
export function afterAdministrationWrite(invalidate: () => void) {
  return (accepted: unknown, error: Error | null) => {
    if (
      accepted !== undefined ||
      (error instanceof ApiError &&
        (error.kind === "http" ||
          error.kind === "network" ||
          error.kind === "schema"))
    ) {
      invalidate();
    }
  };
}
