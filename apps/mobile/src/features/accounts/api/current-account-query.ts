import { queryOptions, type QueryClient } from "@tanstack/react-query";
import {
  getGetAccountPhotoQueryKey,
  getGetMyAccountQueryKey,
  getMyAccount,
} from "../../../../.generated/mobile";
import { ApiError } from "@/shared/api/api-fetch";
import { isResourceReadRefused } from "@/shared/api/access-denied";
import type { AccountResponse } from "../../../../.generated/schemas/index.zod";
import type { AccountSession } from "../session/account-session-provider";

const currentAccountKey = getGetMyAccountQueryKey();

/** Read the original account after an async handoff. Its UUID can change within one private client. */
export function currentAccountFor(
  client: QueryClient,
  accountId: string | null,
) {
  const account = client.getQueryData<AccountResponse | null>(
    currentAccountKey,
  );
  return account?.accountId === accountId ? account : undefined;
}

/**
 * Shares one read between native identity and feature observers, without establishing an account.
 * Technical failures retain known data; refusal withdraws it until a successful read.
 * Null withdraws refused data through Query's public cache API; the attempt still rejects.
 * Screen observers reuse the read started by session establishment, foreground, refresh or invalidation.
 */
export function currentAccountQuery(
  session: Pick<AccountSession, "status" | "getCredentials">,
) {
  return queryOptions<AccountResponse | null>({
    queryKey: currentAccountKey,
    enabled: session.status === "authenticated",
    staleTime: Infinity,
    refetchOnMount: false,
    retryOnMount: false,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    queryFn: async ({ signal, client, queryKey }) => {
      const previous = client.getQueryData<AccountResponse | null>(queryKey);
      try {
        const credentials = await session.getCredentials();
        const account = await getMyAccount({
          signal,
          headers: { Authorization: `Bearer ${credentials.accessToken}` },
        });
        signal.throwIfAborted();
        if (
          previous?.hasPhoto &&
          (!account.hasPhoto || previous.accountId !== account.accountId)
        ) {
          await withdrawProfilePhoto(client, previous.accountId);
        }
        return account;
      } catch (error) {
        if (signal.aborted) {
          throw new ApiError("cancelled");
        }
        if (isResourceReadRefused(error)) {
          await withdrawCurrentAccount(client);
        }
        throw error;
      }
    },
  });
}

/** A refused account read and a nonrenewable native session withdraw the same profile and image. */
export async function withdrawCurrentAccount(client: QueryClient) {
  const account = client.getQueryData<AccountResponse | null>(
    currentAccountKey,
  );
  client.setQueryData<AccountResponse | null>(currentAccountKey, null);
  if (account?.hasPhoto) {
    await withdrawProfilePhoto(client, account.accountId);
  }
}

/** Withdraws the previous image and stops any older attempt from restoring it. */
export async function withdrawProfilePhoto(
  client: QueryClient,
  accountId: string,
) {
  const queryKey = getGetAccountPhotoQueryKey(accountId);
  await client.cancelQueries({ queryKey, exact: true });
  client.setQueryData<string | null>(queryKey, (uri) =>
    uri === undefined ? undefined : null,
  );
  await client.invalidateQueries({
    queryKey,
    exact: true,
    refetchType: "none",
  });
}

/**
 * Publishes a confirmed command only for its original account.
 * Even an empty cache may have an older read in flight. A known replacement owns its read.
 */
export async function updateCurrentAccount(
  client: QueryClient,
  accountId: string,
  update: (current: AccountResponse) => AccountResponse | null,
) {
  const current = client.getQueryData<AccountResponse | null>(
    currentAccountKey,
  );
  if (current && current.accountId !== accountId) {
    return;
  }
  await client.cancelQueries({ queryKey: currentAccountKey, exact: true });
  const latest = currentAccountFor(client, accountId);
  if (!latest) {
    return;
  }
  const accepted = update(latest);
  client.setQueryData(currentAccountKey, accepted);
  if (latest.hasPhoto && !accepted?.hasPhoto) {
    await withdrawProfilePhoto(client, accountId);
  }
}

/** Only the canonical account-absence problem permits absence-specific recovery; a bare 404 does not. */
export function isAccountMissing(error: unknown): boolean {
  return (
    error instanceof ApiError &&
    error.kind === "http" &&
    error.status === 404 &&
    error.problem?.type === "urn:blockout:problem:not-found"
  );
}
