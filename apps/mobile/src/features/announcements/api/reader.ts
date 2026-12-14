import {
  queryOptions,
  useMutation,
  useQuery,
  useQueryClient,
} from "@tanstack/react-query";
import {
  getAnnouncementImage,
  getCurrentAnnouncement,
  getGetAnnouncementImageQueryKey,
  getGetAnnouncementImageUrl,
  getGetCurrentAnnouncementQueryKey,
  getRecordAnnouncementEventMutationKey,
  recordAnnouncementEvent,
  type RecordAnnouncementEventMutationVariables,
} from "../../../../.generated/mobile";
import type {
  AnnouncementEventKindEnum,
  AnnouncementImageResponse,
  CurrentAnnouncementResponse,
} from "../../../../.generated/schemas/index.zod";
import { useOrdinaryRequest } from "@/features/access/ordinary-request";
import { useAccountSession } from "@/features/accounts/current-account";
import { ApiError, resolveBackendUrl } from "@/shared/api/api-fetch";
import { binaryImagePreview } from "@/shared/api/binary-image-preview";

export type Announcement = NonNullable<
  CurrentAnnouncementResponse["announcement"]
>;

/** Only an explicit personal bypass needs credentials, including for images and counts. */
function useReader() {
  const { admitted, bypass, request } = useOrdinaryRequest();
  const session = useAccountSession();
  const enabled =
    admitted &&
    (!bypass ||
      (session.subject === bypass.subject &&
        session.accountId === bypass.accountId));

  async function options(signal?: AbortSignal) {
    if (!enabled) {
      throw new ApiError("cancelled");
    }
    const headers = bypass
      ? {
          Authorization: `Bearer ${(await session.getCredentials()).accessToken}`,
        }
      : undefined;
    return request({ signal, headers });
  }

  return { enabled, bypass, options };
}

/** The launch, return and tap handlers decide when to read, independently of Query focus. */
export function useCurrentAnnouncement() {
  const { bypass, options } = useReader();
  const client = useQueryClient();
  const current = queryOptions({
    queryKey: [...getGetCurrentAnnouncementQueryKey(), bypass],
    gcTime: 0,
    retry: false,
    networkMode: "always",
    queryFn: async ({ signal }) =>
      getCurrentAnnouncement(await options(signal)),
  });
  const { data, refetch } = useQuery({ ...current, enabled: false });
  return {
    data,
    refetch,
    bypass: !!bypass,
    prefetch() {
      // Query otherwise reuses an unfinished first read, even with cancelRefetch.
      void client.cancelQueries({ queryKey: current.queryKey, exact: true });
      return client.prefetchQuery(current);
    },
    ready: () => client.getQueryData(current.queryKey),
  };
}

export function useAnnouncementImage(
  id: string,
  image: AnnouncementImageResponse,
) {
  const { enabled, bypass, options } = useReader();
  const available =
    enabled &&
    resolveBackendUrl(image.url)?.pathname ===
      getGetAnnouncementImageUrl(id, image.id);
  const query = useQuery({
    queryKey: [...getGetAnnouncementImageQueryKey(id, image.id), bypass],
    enabled: available,
    gcTime: 0,
    queryFn: async ({ signal }) => {
      const blob = await getAnnouncementImage(
        id,
        image.id,
        await options(signal),
      );
      return binaryImagePreview(blob, signal);
    },
  });
  if (!available || query.isError) {
    return undefined;
  }
  return query.isLoading ? null : query.data;
}

/** Best effort only. A lost count must never replay or block a reader action. */
export function useRecordAnnouncementEvent() {
  const { options } = useReader();
  const { mutate } = useMutation({
    mutationKey: getRecordAnnouncementEventMutationKey(),
    gcTime: 0,
    mutationFn: async ({
      id,
      data,
    }: RecordAnnouncementEventMutationVariables) =>
      recordAnnouncementEvent(id, data, await options()),
  });
  return (id: string, kind: AnnouncementEventKindEnum) =>
    mutate({ id, data: { kind } });
}
