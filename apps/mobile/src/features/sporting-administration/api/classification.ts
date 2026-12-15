import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  getGetDivisionQueryKey,
  getSetDivisionActivityMutationKey,
  getSetPackClassificationMutationKey,
  getSetPoolClassificationMutationKey,
  setDivisionActivity,
  setPackClassification,
  setPoolClassification,
} from "../../../../.generated/mobile";
import type {
  AccountPermissionsResponse,
  SetClassificationRequest,
  SetDivisionActivityRequest,
} from "../../../../.generated/schemas/index.zod";
import { captureCurrentRead } from "@/shared/query/capture-current-read";
import {
  afterAdministrationWrite,
  useAdministrationCapabilities,
} from "@/features/access/admission";
import { canReadDivisions } from "@/features/access/division-catalog-access";
import { useOperationalVersionAdmission } from "@/features/access/operational-version-admission";
import {
  invalidateClassificationReads,
  invalidateDivisionCatalogue,
  invalidateMappingReads,
  invalidateSportingReads,
} from "./invalidate-sporting-reads";
import { createSportingAdministrationQueries } from "./sporting-administration-queries";

/** Original correction scope; neither presentation nor identity is writable here. */
export interface ClassificationTarget {
  kind: "pack" | "pool";
  id: string;
}

/** Distinct server permissions; division reads accept any sporting-administration capability. */
type SportingAction =
  "classification" | "lifecycle" | "divisions" | "presentation";

/** The canonical action grants are shared by rendered availability and request-time authorization. */
function hasSportingPermission(
  grants: AccountPermissionsResponse | undefined,
  action: SportingAction,
) {
  if (action === "presentation") {
    return grants?.manageSportingPresentation === true;
  }
  if (action === "classification") {
    return grants?.manageSportingClassification === true;
  }
  if (action === "lifecycle") {
    return grants?.manageDivisionLifecycle === true;
  }
  return canReadDivisions(grants);
}

/** Presents the current action grant and prepares original-principal credentials. */
export function useSportingAuthority(action: SportingAction) {
  const capabilities = useAdministrationCapabilities();
  const version = useOperationalVersionAdmission();
  const enabled =
    hasSportingPermission(capabilities.permissions, action) &&
    version.satisfied;

  return { ...capabilities, enabled };
}

/** Reads complete settings and submits a single atomic correction through generated transport. */
export function useClassification(
  target: ClassificationTarget,
  authority: ReturnType<typeof useSportingAuthority>,
) {
  const client = useQueryClient();
  const queries = createSportingAdministrationQueries(authority);
  const options =
    target.kind === "pack"
      ? queries.packClassification(target.id)
      : queries.poolClassification(target.id);
  const queryKey = options.queryKey;
  const query = useQuery(options);

  /** Refreshes the edited resource and dependent views after an explicit mutation attempt. */
  function invalidateReads() {
    void client.invalidateQueries({ queryKey, exact: true });
    invalidateDivisionCatalogue(client);
    invalidateClassificationReads(client, queryKey);
    invalidateMappingReads(client);
    invalidateSportingReads(client);
  }

  const save = useMutation({
    mutationKey: [
      ...queryKey,
      ...(target.kind === "pack"
        ? getSetPackClassificationMutationKey()
        : getSetPoolClassificationMutationKey()),
    ],
    mutationFn: async (body: SetClassificationRequest) => {
      const options = await authority.command("manageSportingClassification");
      return target.kind === "pack"
        ? setPackClassification(target.id, body, options)
        : setPoolClassification(target.id, body, options);
    },
    onMutate: () => captureCurrentRead(client, queryKey),
    onSuccess: (accepted, _variables, isCurrent) => {
      if (isCurrent()) {
        client.setQueryData(queryKey, accepted);
      }
    },
    onSettled: afterAdministrationWrite(invalidateReads),
  });
  return { query, save };
}

/** Configuration list includes inactive entries for lifecycle context; consumers filter assignable choices. */
export function useDivisions(enabled = true) {
  const authority = useSportingAuthority("divisions");
  const options = createSportingAdministrationQueries(authority).divisions();
  const query = useQuery({ ...options, enabled: options.enabled && enabled });
  return { authority, query };
}

/** Activity is a separate desired-state mutation with normal invalidation. */
export function useDivisionActivity(id: string) {
  const authority = useSportingAuthority("lifecycle");
  const client = useQueryClient();
  const queryKey = getGetDivisionQueryKey(id);

  /** Invalidates the original division and affected administration/public projections after settlement. */
  function invalidateReads() {
    void client.invalidateQueries({ queryKey, exact: true });
    invalidateDivisionCatalogue(client);
    invalidateClassificationReads(client);
    invalidateSportingReads(client);
  }

  const save = useMutation({
    mutationKey: [...queryKey, ...getSetDivisionActivityMutationKey()],
    mutationFn: async (body: SetDivisionActivityRequest) => {
      const options = await authority.request();
      if (
        !authority.hasCurrentGrant("manageDivisionLifecycle") ||
        client.getQueryData(queryKey) == null
      ) {
        return undefined;
      }
      return setDivisionActivity(id, body, options);
    },
    onSettled: afterAdministrationWrite(invalidateReads),
  });
  return { authority, save };
}
