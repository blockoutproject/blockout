import {
  queryOptions,
  useMutation,
  useQuery,
  useQueryClient,
} from "@tanstack/react-query";
import {
  changeAccountProfile,
  getAccountPhoto,
  getChangeAccountProfileMutationKey,
  getGetAccountPhotoQueryKey,
  getGetMyAccountQueryKey,
} from "../../../../.generated/mobile";
import type {
  AccountResponse,
  ChangeAccountProfileBody,
} from "../../../../.generated/schemas/index.zod";
import { isResourceReadRefused } from "@/shared/api/access-denied";
import { ApiError } from "@/shared/api/api-fetch";
import { binaryImagePreview } from "@/shared/api/binary-image-preview";
import { useOrdinaryRequest } from "@/features/access/ordinary-request";
import { useAccountSession } from "../session/account-session-provider";
import {
  currentAccountFor,
  updateCurrentAccount,
  withdrawProfilePhoto,
} from "./current-account-query";

/** Only this account's save suspends its profile refresh. */
export function profileSaveKey(accountId: string | undefined) {
  return [...getChangeAccountProfileMutationKey(), accountId];
}

/** Publishes confirmed profile fields to the original private account before ordinary read invalidation. */
export function useProfileEditing(accountId: string) {
  const { request } = useOrdinaryRequest();
  const session = useAccountSession();
  const client = useQueryClient();
  const photoKey = getGetAccountPhotoQueryKey(accountId);
  const currentKey = getGetMyAccountQueryKey();

  const save = useMutation({
    mutationKey: profileSaveKey(accountId),
    mutationFn: async (body: ChangeAccountProfileBody) => {
      const credentials = await session.getCredentials();
      if (!currentAccountFor(client, accountId)) {
        throw new ApiError("cancelled");
      }
      return changeAccountProfile(
        accountId,
        body,
        request({
          headers: { Authorization: `Bearer ${credentials.accessToken}` },
        }),
      );
    },
    onSuccess: async (accepted, body) => {
      if (
        session.status !== "authenticated" ||
        session.accountId !== accountId
      ) {
        return;
      }
      if (
        body.metadata.photoAction === "replace" &&
        currentAccountFor(client, accountId)
      ) {
        await withdrawProfilePhoto(client, accountId);
      }
      await updateCurrentAccount(client, accountId, (current) => ({
        ...current,
        username: accepted.username,
        hasPhoto: accepted.hasPhoto,
      }));
    },
    onSettled: (_data, _error, body) => {
      // Keep recovery for a withdrawn account without restarting a replacement's read.
      const current = client.getQueryData<AccountResponse | null>(currentKey);
      if (!current || current.accountId === accountId) {
        void client.invalidateQueries({ queryKey: currentKey, exact: true });
      }
      if (body.metadata.photoAction) {
        void client.invalidateQueries({ queryKey: photoKey, exact: true });
      }
    },
  });
  return { save };
}

/** Keeps the owner-only photo in the private session cache between visits; the owner refreshes explicitly or after a save. */
export function useProfilePhoto(accountId: string, enabled: boolean) {
  const { request } = useOrdinaryRequest();
  const session = useAccountSession();
  return useQuery(
    queryOptions<string | null>({
      queryKey: getGetAccountPhotoQueryKey(accountId),
      enabled: enabled && session.status === "authenticated",
      staleTime: Infinity,
      gcTime: Infinity,
      queryFn: async ({ signal, client, queryKey }) => {
        try {
          const credentials = await session.getCredentials();
          const options = request({
            signal,
            headers: { Authorization: `Bearer ${credentials.accessToken}` },
          });
          const blob = await getAccountPhoto(accountId, options);
          const uri = await binaryImagePreview(blob, options.signal);
          if (options.signal?.aborted) {
            throw new ApiError("cancelled");
          }
          return uri;
        } catch (error) {
          if (signal.aborted) {
            throw new ApiError("cancelled");
          }
          // Null removes only the URI; Query's accepted-read timestamp distinguishes refresh from initial failure.
          if (isResourceReadRefused(error)) {
            client.setQueryData<string | null>(queryKey, null, {
              updatedAt: client.getQueryState(queryKey)?.dataUpdatedAt ?? 0,
            });
          }
          throw error;
        }
      },
    }),
  );
}
