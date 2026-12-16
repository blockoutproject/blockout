import {
  skipToken,
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
} from "@tanstack/react-query";
import { File } from "expo-file-system";
import {
  changeAnnouncement,
  discardAnnouncementDraft,
  getAnnouncementDraft,
  getAnnouncementOverview,
  getChangeAnnouncementMutationKey,
  getDiscardAnnouncementDraftMutationKey,
  getEditableAnnouncement,
  getGetAnnouncementDraftQueryKey,
  getGetAnnouncementOverviewQueryKey,
  getGetCurrentAnnouncementQueryKey,
  getGetEditableAnnouncementQueryKey,
  getGetMyAccountQueryKey,
  getGetOperatorAnnouncementImageQueryKey,
  getGetOperatorAnnouncementImageUrl,
  getListAnnouncementHistoryQueryKey,
  getOperatorAnnouncementImage,
  getPublishAnnouncementMutationKey,
  getRemoveAnnouncementMutationKey,
  getSaveAnnouncementDraftMutationKey,
  listAnnouncementHistory,
  publishAnnouncement,
  removeAnnouncement,
  saveAnnouncementDraft,
  type ChangeAnnouncementMutationVariables,
} from "../../../../.generated/mobile";
import type {
  AnnouncementImageResponse,
  EditableAnnouncementResponse,
  PublishAnnouncementBody,
  SaveAnnouncementDraftBody,
} from "../../../../.generated/schemas/index.zod";
import { useOrdinaryRequest } from "@/features/access/ordinary-request";
import {
  currentAccountFor,
  useAccountAvailability,
} from "@/features/accounts/current-account";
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
    return (
      currentAccountFor(client, accountId)?.permissions.manageAnnouncements ===
      true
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

  /** Only the overview needs an immediate reread after a successful change. */
  function refresh(id?: string) {
    const source = id
      ? getGetEditableAnnouncementQueryKey(id)
      : getGetAnnouncementDraftQueryKey();
    void client.invalidateQueries({
      queryKey: [...key, ...source],
      refetchType: "none",
    });
    void client.invalidateQueries({ queryKey: key, exact: true });
  }

  function refreshPublication(id?: string) {
    const queryKey = getGetCurrentAnnouncementQueryKey();
    // A check begun before the edit cannot restore the old shortcut on return.
    void client.cancelQueries({ queryKey });
    void client.invalidateQueries({ queryKey, refetchType: "none" });
    refresh(id);
  }

  return { enabled, key, request, refresh, refreshPublication };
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

export function useAnnouncementHistory() {
  const { enabled, key, request } = useOperator();
  return useInfiniteQuery({
    queryKey: [...key, ...getListAnnouncementHistoryQueryKey()],
    gcTime: 0,
    initialPageParam: undefined as string | undefined,
    queryFn: async ({ pageParam, signal }) =>
      listAnnouncementHistory({ cursor: pageParam }, await request(signal)),
    getNextPageParam: (page) => page.nextCursor,
    enabled: (query) => enabled && query.state.status !== "error",
  });
}

export function useAnnouncementDraft(open = true) {
  const { enabled, key, request } = useOperator();
  return useQuery({
    queryKey: [...key, ...getGetAnnouncementDraftQueryKey()],
    gcTime: 0,
    queryFn: async ({ signal }) => getAnnouncementDraft(await request(signal)),
    enabled: (query) => open && enabled && query.state.status !== "error",
  });
}

export function useEditableAnnouncement(id?: string) {
  const { enabled, key, request } = useOperator();
  return useQuery({
    queryKey: [...key, ...getGetEditableAnnouncementQueryKey(id ?? "")],
    gcTime: 0,
    queryFn: id
      ? async ({ signal }) => getEditableAnnouncement(id, await request(signal))
      : skipToken,
    enabled: (query) => !!id && enabled && query.state.status !== "error",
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
  const { request, refresh, refreshPublication } = useOperator();
  const onSuccess = () => refresh();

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
    onSuccess: () => refreshPublication(),
  });
  const change = useMutation({
    mutationKey: getChangeAnnouncementMutationKey(),
    mutationFn: async ({ id, data }: ChangeAnnouncementMutationVariables) =>
      changeAnnouncement(id, data, await request()),
    gcTime: 0,
    onSuccess: (_, { id }) => refreshPublication(id),
  });
  return { save, discard, publish, change };
}

export function useRemoveAnnouncement() {
  const { request, refreshPublication } = useOperator();
  return useMutation({
    mutationKey: getRemoveAnnouncementMutationKey(),
    mutationFn: async ({
      id,
      stage,
    }: Pick<EditableAnnouncementResponse, "id" | "stage">) =>
      removeAnnouncement(id, { stage }, await request()),
    gcTime: 0,
    onSuccess: (_, { id }) => refreshPublication(id),
  });
}
