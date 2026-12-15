import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { File } from "expo-file-system";
import {
  discardAnnouncementDraft,
  getAnnouncementDraft,
  getAnnouncementOverview,
  getDiscardAnnouncementDraftMutationKey,
  getGetAnnouncementDraftQueryKey,
  getGetAnnouncementOverviewQueryKey,
  getGetMyAccountQueryKey,
  getGetOperatorAnnouncementImageQueryKey,
  getGetOperatorAnnouncementImageUrl,
  getOperatorAnnouncementImage,
  getPublishAnnouncementMutationKey,
  getSaveAnnouncementDraftMutationKey,
  publishAnnouncement,
  saveAnnouncementDraft,
} from "../../../../.generated/mobile";
import type {
  AccountResponse,
  AnnouncementImageResponse,
  PublishAnnouncementBody,
  SaveAnnouncementDraftBody,
} from "../../../../.generated/schemas/index.zod";
import { useOrdinaryRequest } from "@/features/access/ordinary-request";
import { useAccountAvailability } from "@/features/accounts/current-account";
import { isAccessDenied } from "@/shared/api/access-denied";
import {
  ApiError,
  resolveBackendUrl,
  type ApiFetchOptions,
} from "@/shared/api/api-fetch";
import { binaryImagePreview } from "@/shared/api/binary-image-preview";
import { withdrawCachedRead } from "@/shared/api/withdraw-cached-read";

/** The account client owns the session. Scope all private reads to its current business account. */
function useOperator() {
  const client = useQueryClient();
  const { session, account, usable } = useAccountAvailability();
  const admission = useOrdinaryRequest();
  const { accountId } = session;
  const key = [...getGetAnnouncementOverviewQueryKey(), accountId];
  const enabled =
    admission.admitted &&
    usable &&
    account.data?.permissions?.manageAnnouncements === true;

  function stillGranted() {
    const current = client.getQueryData<AccountResponse | null>(
      getGetMyAccountQueryKey(),
    );
    return (
      current?.accountId === accountId &&
      current.permissions?.manageAnnouncements === true
    );
  }

  async function request(signal?: AbortSignal): Promise<ApiFetchOptions> {
    const credentials = await session.getCredentials();
    if (!enabled || !stillGranted()) {
      throw new ApiError("cancelled");
    }
    const options = admission.request({
      signal,
      headers: { Authorization: `Bearer ${credentials.accessToken}` },
    });
    return {
      ...options,
      onHttpError(error) {
        if (!stillGranted()) {
          return;
        }
        options.onHttpError?.(error);
        if (isAccessDenied(error)) {
          // A refusal on any protected operation also withdraws mounted siblings, including previews.
          for (const query of client
            .getQueryCache()
            .findAll({ queryKey: key })) {
            void query.cancel({ silent: true });
            withdrawCachedRead(query, error);
          }
          void client.invalidateQueries({
            queryKey: getGetMyAccountQueryKey(),
          });
        }
      },
    };
  }

  return { client, enabled, key, request };
}

export function useAnnouncementOverview() {
  const { enabled, key, request } = useOperator();
  return useQuery({
    queryKey: key,
    gcTime: 0,
    queryFn: async ({ signal }) =>
      getAnnouncementOverview(await request(signal)),
    enabled: (query) => enabled && query.state.status !== "error",
  });
}

export function useAnnouncementDraft() {
  const { enabled, key, request } = useOperator();
  return useQuery({
    queryKey: [...key, ...getGetAnnouncementDraftQueryKey()],
    gcTime: 0,
    queryFn: async ({ signal }) => getAnnouncementDraft(await request(signal)),
    enabled: (query) => enabled && query.state.status !== "error",
  });
}

/** Only local Expo files or the operator endpoint for the exact descriptor can supply bytes. */
export function useOperatorImage(image: AnnouncementImageResponse) {
  const { enabled, key, request } = useOperator();
  const local = image.file instanceof File ? image.file.uri : undefined;
  const retained =
    !local &&
    resolveBackendUrl(image.url)?.pathname ===
      getGetOperatorAnnouncementImageUrl(image.id);
  const query = useQuery({
    queryKey: [...key, ...getGetOperatorAnnouncementImageQueryKey(image.id)],
    enabled: enabled && retained,
    // The preview shares the editor's mounted private image. The last observer releases it.
    refetchOnMount: false,
    gcTime: 0,
    queryFn: async ({ signal }) => {
      const blob = await getOperatorAnnouncementImage(
        image.id,
        await request(signal),
      );
      return binaryImagePreview(blob, signal);
    },
  });
  if (!enabled) {
    return undefined;
  }
  if (!retained || query.isError) {
    return local;
  }
  return query.isLoading ? null : query.data;
}

export function useAnnouncementActions() {
  const { client, key, request } = useOperator();

  /** The editor closes on acceptance. Only the overview needs an immediate reread. */
  function onSuccess() {
    void client.invalidateQueries({
      queryKey: [...key, ...getGetAnnouncementDraftQueryKey()],
      refetchType: "none",
    });
    void client.invalidateQueries({ queryKey: key, exact: true });
  }

  const save = useMutation({
    mutationKey: getSaveAnnouncementDraftMutationKey(),
    mutationFn: async (body: SaveAnnouncementDraftBody) =>
      saveAnnouncementDraft(body, await request()),
    gcTime: 0,
    onSuccess,
  });
  const discard = useMutation({
    mutationKey: getDiscardAnnouncementDraftMutationKey(),
    mutationFn: async () => discardAnnouncementDraft(await request()),
    gcTime: 0,
    onSuccess,
  });
  const publish = useMutation({
    mutationKey: getPublishAnnouncementMutationKey(),
    mutationFn: async (body: PublishAnnouncementBody) =>
      publishAnnouncement(body, await request()),
    gcTime: 0,
    onSuccess,
  });
  return { save, discard, publish };
}
