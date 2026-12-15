import { useIsMutating, useQueryClient } from "@tanstack/react-query";
import { getGetAccountPhotoQueryKey } from "../../../../.generated/mobile";
import type { useCurrentAccount } from "./use-current-account";
import { profileSaveKey } from "./use-profile-editing";

/** Shares the existing account/photo gesture; required reads own their card and optional photo failure adds no notice. */
export function useProfileRefresh(
  account: ReturnType<typeof useCurrentAccount>,
) {
  const client = useQueryClient();
  const mutationKey = profileSaveKey(account.data?.accountId);
  const saving = useIsMutating({ mutationKey }) > 0;

  /** Rereads the account then its active optional photo; neither read alters a mounted draft or repeats a save. */
  async function refresh() {
    if (client.isMutating({ mutationKey })) {
      return;
    }
    const result = await account.refetch({ cancelRefetch: false });
    if (result.isError || !result.data?.hasPhoto) {
      return;
    }
    if (
      client.isMutating({ mutationKey: profileSaveKey(result.data.accountId) })
    ) {
      return;
    }
    await client.refetchQueries({
      queryKey: getGetAccountPhotoQueryKey(result.data.accountId),
      exact: true,
      type: "active",
    });
  }

  return { saving, refresh };
}
