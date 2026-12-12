import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { File } from "expo-file-system";
import { useAccountSession } from "@/features/accounts/current-account";
import {
  getAnnouncementSettings,
  getGetAnnouncementSettingsQueryKey,
  getPublishAnnouncementMutationKey,
  getWithdrawAnnouncementMutationKey,
  publishAnnouncement,
  withdrawAnnouncement,
} from "../../../../.generated/mobile";
import type {
  AnnouncementFormatEnum,
  AnnouncementSlotSummary,
  GetAnnouncementSettings200,
  PublishAnnouncementRequest,
} from "../../../../.generated/schemas/index.zod";

/** Reads and writes the two announcement slots within the current private Query lifetime. */
export function useAnnouncementSettings(enabled: boolean) {
  const session = useAccountSession();
  const client = useQueryClient();
  const queryKey = getGetAnnouncementSettingsQueryKey();

  async function request() {
    const credentials = await session.getCredentials();
    return { headers: { Authorization: `Bearer ${credentials.accessToken}` } };
  }

  const query = useQuery({
    queryKey,
    enabled,
    gcTime: 0,
    queryFn: async ({ signal }) =>
      getAnnouncementSettings({ ...(await request()), signal }),
  });

  function invalidate() {
    void client.invalidateQueries({ queryKey, exact: true });
  }

  /** An acknowledgement informs the next command without recovering a refused read. */
  function accept(
    format: AnnouncementFormatEnum,
    previousId: string | null,
    accepted: AnnouncementSlotSummary,
  ) {
    if (client.getQueryState(queryKey)?.status === "success") {
      client.setQueryData<GetAnnouncementSettings200>(queryKey, (current) =>
        current?.[format].publicationId === previousId
          ? { ...current, [format]: accepted }
          : undefined,
      );
    }
  }

  const publish = useMutation({
    mutationKey: [...queryKey, ...getPublishAnnouncementMutationKey()],
    mutationFn: async ({
      format,
      metadata,
      images,
    }: {
      format: AnnouncementFormatEnum;
      metadata: PublishAnnouncementRequest;
      images?: File[];
    }) => {
      return publishAnnouncement(format, { metadata, images }, await request());
    },
    onSuccess: (accepted, { format, metadata }) =>
      accept(format, metadata.expectedPublicationId, accepted),
    onSettled: invalidate,
  });

  const withdraw = useMutation({
    mutationKey: [...queryKey, ...getWithdrawAnnouncementMutationKey()],
    mutationFn: async ({
      format,
      publicationId,
    }: {
      format: AnnouncementFormatEnum;
      publicationId: string;
    }) => withdrawAnnouncement(format, publicationId, await request()),
    onSuccess: (_, { format, publicationId }) =>
      accept(format, publicationId, { publicationId: null }),
    onSettled: invalidate,
  });

  return { query, publish, withdraw };
}
