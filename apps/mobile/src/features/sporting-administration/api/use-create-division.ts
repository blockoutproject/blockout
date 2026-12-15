import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
  createDivision,
  getCreateDivisionMutationKey,
  getGetDivisionQueryKey,
} from "../../../../.generated/mobile";
import type { PresentationValues } from "../schemas/presentation-schema";
import { afterAdministrationWrite } from "@/features/access/admission";
import { useSportingAuthority } from "./classification";
import { invalidateDivisionCatalogue } from "./invalidate-sporting-reads";
import { toDivisionBody } from "./presentation-request";

/** Sends the editorial command without a catalogue prerequisite. */
export function useCreateDivision() {
  const authority = useSportingAuthority("lifecycle");
  const client = useQueryClient();

  /** Read the original cache at dispatch and settlement, including after this visit unmounts. */
  function hasCurrentGrant() {
    return authority.hasCurrentGrant("manageDivisionLifecycle");
  }

  const save = useMutation({
    mutationKey: getCreateDivisionMutationKey(),
    mutationFn: async (values: PresentationValues) => {
      const options = await authority.command("manageDivisionLifecycle");
      return createDivision(toDivisionBody(values), options);
    },
    onSuccess: (accepted) => {
      const queryKey = getGetDivisionQueryKey(accepted.id);
      const read = client.getQueryState(queryKey);
      // Seed only an unread detail. Even an in-flight or failed read owns its editor's baseline.
      if (
        hasCurrentGrant() &&
        (!read || (read.status === "pending" && read.fetchStatus === "idle"))
      ) {
        client.setQueryData(queryKey, accepted);
      }
    },
    // An independently mounted catalogue can refresh even after this visit has closed.
    onSettled: afterAdministrationWrite(() =>
      invalidateDivisionCatalogue(client),
    ),
  });

  return { authority, save, hasCurrentGrant };
}
