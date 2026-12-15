import { useApplicationAccess } from "../queries/use-application-access";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  changeApplicationVersionSettings,
  getChangeApplicationVersionSettingsMutationKey,
} from "../../../../.generated/mobile";
import type { ChangeApplicationVersionsRequest } from "../../../../.generated/schemas/index.zod";
import { createApplicationVersionsQueryOptions } from "./access-settings-queries";
import {
  afterAdministrationWrite,
  useAdministrationCapabilities,
} from "./use-administration-capabilities";

/** Reads one settings group and lets normal Query invalidation refresh its server projections. */
export function useApplicationVersionsSettings() {
  const { session, account, permissions, request, command } =
    useAdministrationCapabilities();
  const canManage = permissions?.manageApplicationVersions === true;
  const client = useQueryClient();
  const { invalidate: invalidateAccess } = useApplicationAccess();
  const options = createApplicationVersionsQueryOptions({
    enabled: canManage,
    request,
  });
  const queryKey = options.queryKey;
  const query = useQuery(options);

  /** Refreshes the private editor and complete admission result after an attempted write. */
  function invalidate() {
    void client.invalidateQueries({ queryKey, exact: true });
    void invalidateAccess();
  }

  const content = useMutation({
    mutationKey: [
      ...queryKey,
      ...getChangeApplicationVersionSettingsMutationKey(),
      session.accountId,
    ],
    mutationFn: async (body: ChangeApplicationVersionsRequest) =>
      changeApplicationVersionSettings(
        body,
        await command("manageApplicationVersions"),
      ),
    onSettled: afterAdministrationWrite(invalidate),
  });
  return { account, canManage, query, content };
}
