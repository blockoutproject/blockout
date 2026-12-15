import { useApplicationAccess } from "../queries/use-application-access";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  changeMaintenanceSettings,
  getChangeMaintenanceSettingsMutationKey,
  getSetMaintenanceActivationMutationKey,
  setMaintenanceActivation,
} from "../../../../.generated/mobile";
import type {
  ChangeMaintenanceRequest,
  MaintenanceSettingsResponse,
  SetMaintenanceActivationRequest,
} from "../../../../.generated/schemas/index.zod";
import { captureCurrentRead } from "@/shared/query/capture-current-read";
import { createMaintenanceSettingsQueryOptions } from "./access-settings-queries";
import {
  afterAdministrationWrite,
  useAdministrationCapabilities,
} from "./use-administration-capabilities";

/** Reads one settings group and lets normal Query invalidation refresh its server projections. */
export function useMaintenanceSettings() {
  const { session, account, permissions, request, command } =
    useAdministrationCapabilities();
  const canManage = permissions?.manageMaintenance === true;
  const client = useQueryClient();
  const { invalidate: invalidateAccess } = useApplicationAccess();
  const options = createMaintenanceSettingsQueryOptions({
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

  const settlement = {
    onMutate: () => captureCurrentRead(client, queryKey),
    onSuccess(
      accepted: MaintenanceSettingsResponse,
      _body: unknown,
      isCurrent: () => boolean,
    ) {
      if (isCurrent()) {
        client.setQueryData(queryKey, accepted);
      }
    },
    onSettled: afterAdministrationWrite(invalidate),
  };

  // The settings are global, but pending actions belong to the business account that submitted them.
  const content = useMutation({
    mutationKey: [
      ...queryKey,
      ...getChangeMaintenanceSettingsMutationKey(),
      session.accountId,
    ],
    mutationFn: async (body: ChangeMaintenanceRequest) =>
      changeMaintenanceSettings(body, await command("manageMaintenance")),
    ...settlement,
  });
  const activation = useMutation({
    mutationKey: [
      ...queryKey,
      ...getSetMaintenanceActivationMutationKey(),
      session.accountId,
    ],
    mutationFn: async (body: SetMaintenanceActivationRequest) =>
      setMaintenanceActivation(body, await command("manageMaintenance")),
    ...settlement,
  });
  return { account, canManage, query, content, activation };
}
