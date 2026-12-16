import {
  noop,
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

/** Image IDs identify immutable bytes. Never retain credentialed reads after dismissal. */
function imageQuery(
  { enabled, bypass, options }: ReturnType<typeof useReader>,
  id: string,
  image: AnnouncementImageResponse,
) {
  return queryOptions({
    queryKey: [...getGetAnnouncementImageQueryKey(id, image.id), bypass],
    enabled:
      enabled &&
      resolveBackendUrl(image.url)?.pathname ===
        getGetAnnouncementImageUrl(id, image.id),
    staleTime: Infinity,
    gcTime: bypass ? 0 : undefined,
    queryFn: async ({ signal }) => {
      const blob = await getAnnouncementImage(
        id,
        image.id,
        await options(signal),
      );
      return binaryImagePreview(blob, signal);
    },
  });
}

export function useAnnouncementImage(
  id: string,
  image: AnnouncementImageResponse,
) {
  const reader = useReader();
  const request = imageQuery(reader, id, image);
  const query = useQuery(request);
  const available = request.enabled && !query.isError;
  return {
    uri: available ? (query.isLoading ? null : query.data) : undefined,
    cacheInMemory: !reader.bypass,
  };
}

export function activeAnnouncement(announcement?: Announcement) {
  return announcement && Date.parse(announcement.endsAt) > Date.now()
    ? announcement
    : undefined;
}

const returnFreshness = 60_000;

/** Navigation shares recent reads. Foreground return and voluntary opening require a fresh result. */
export function useCurrentAnnouncement() {
  const reader = useReader();
  const client = useQueryClient();
  const current = queryOptions({
    queryKey: [...getGetCurrentAnnouncementQueryKey(), reader.bypass],
    gcTime: 0,
    retry: false,
    networkMode: "always",
    queryFn: async ({ signal }) => {
      const result = await getCurrentAnnouncement(await reader.options(signal));
      const announcement = activeAnnouncement(result.announcement);
      const cover = announcement?.message.images[0];
      if (!signal.aborted && !reader.bypass && announcement && cover) {
        const image = imageQuery(reader, announcement.id, cover);
        if (image.enabled) {
          void client.query({ ...image, retry: false }).catch(noop);
        }
      }
      return result;
    },
  });
  const { data, refetch } = useQuery({ ...current, enabled: false });
  const ready = () => client.getQueryData(current.queryKey);
  return {
    data,
    refetch,
    ready,
    bypass: !!reader.bypass,
    prefetch(foreground = false) {
      if (foreground) {
        // A read started before backgrounding cannot confirm availability on return.
        void client.cancelQueries({ queryKey: current.queryKey, exact: true });
      }
      const previous = ready()?.announcement;
      const expired = previous && !activeAnnouncement(previous);
      return client
        .query({
          ...current,
          staleTime: foreground || expired ? 0 : returnFreshness,
        })
        .catch(noop);
    },
  };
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
