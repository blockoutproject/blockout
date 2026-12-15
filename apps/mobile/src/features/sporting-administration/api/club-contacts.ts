import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  getClubContacts,
  getGetClubContactsQueryKey,
  getSetClubContactsMutationKey,
  setClubContacts,
} from "../../../../.generated/mobile";
import type {
  ClubContactsResponse,
  SetClubContactsBody,
} from "../../../../.generated/schemas/index.zod";
import { ApiError } from "@/shared/api/api-fetch";
import { captureCurrentRead } from "@/shared/query/capture-current-read";
import { afterAdministrationWrite } from "@/features/access/admission";
import { useSportingAuthority } from "./classification";
import { invalidateSportingReads } from "./invalidate-sporting-reads";
import { createSportingReader } from "./sporting-administration-queries";

export type ClubContacts = ClubContactsResponse;

export type ClubContactPatch = SetClubContactsBody;

/** Keeps private contact reads and acknowledged changes within the original account and club. */
export function useClubContacts(clubId: string, enabled: boolean) {
  const authority = useSportingAuthority("presentation");
  const client = useQueryClient();
  const { accountId } = authority.session;
  const queryKey = [...getGetClubContactsQueryKey(clubId), accountId];
  const read = createSportingReader(authority);
  const query = useQuery<ClubContacts | null>({
    queryKey,
    enabled: enabled && authority.enabled,
    gcTime: 0,
    queryFn: (context) =>
      read(context, (options) => getClubContacts(clubId, options)),
  });

  const save = useMutation({
    mutationKey: [...queryKey, ...getSetClubContactsMutationKey()],
    gcTime: 0,
    mutationFn: async (patch: ClubContactPatch): Promise<ClubContacts> => {
      const options = await authority.command("manageSportingPresentation");
      if (client.getQueryData(queryKey) == null) {
        throw new ApiError("cancelled");
      }
      return setClubContacts(clubId, patch, options);
    },
    onMutate: () => captureCurrentRead(client, queryKey),
    onSuccess: (accepted, _variables, isCurrent) => {
      // Acknowledgement settles the write even if the contact read was withdrawn.
      if (
        authority.hasCurrentGrant("manageSportingPresentation") &&
        isCurrent()
      ) {
        client.setQueryData(queryKey, accepted);
      }
    },
    onSettled: afterAdministrationWrite(() => {
      void client.invalidateQueries({ queryKey, exact: true });
      invalidateSportingReads(client);
    }),
  });
  return { query, save };
}
