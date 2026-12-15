import {
  useMutation,
  useQuery,
  useQueryClient,
  type UseQueryOptions,
} from "@tanstack/react-query";
import {
  getSetClubPresentationMutationKey,
  getSetDivisionPresentationMutationKey,
  getSetPoolPresentationMutationKey,
  getSetTeamPresentationMutationKey,
  setClubPresentation,
  setDivisionPresentation,
  setPoolPresentation,
  setTeamPresentation,
} from "../../../../.generated/mobile";
import type {
  DivisionResponse,
  PoolPresentationResponse,
  SportingPresentationResponse,
} from "../../../../.generated/schemas/index.zod";
import type { PresentationValues } from "../schemas/presentation-schema";
import { captureCurrentRead } from "@/shared/query/capture-current-read";
import { afterAdministrationWrite } from "@/features/access/admission";
import { useSportingAuthority } from "./classification";
import {
  invalidateDivisionCatalogue,
  invalidateMappingReads,
  invalidateSportingReads,
} from "./invalidate-sporting-reads";
import {
  toClubPresentationBody,
  toDivisionBody,
  toPoolPresentationBody,
  toTeamPresentationBody,
} from "./presentation-request";
import { createSportingAdministrationQueries } from "./sporting-administration-queries";

type PresentationDataByKind = {
  club: SportingPresentationResponse;
  team: SportingPresentationResponse;
  pool: PoolPresentationResponse;
  division: DivisionResponse;
};
type PresentationKind = keyof PresentationDataByKind;

/** Stable original target; no identity, classification or activity can be changed by this editor. */
export interface PresentationTarget<
  Kind extends PresentationKind = PresentationKind,
> {
  kind: Kind;
  id: string;
}

/** Validated generated projections retain their resource-specific meaning at the form boundary. */
export type Presentation = {
  [Kind in PresentationKind]: {
    kind: Kind;
    data: PresentationDataByKind[Kind];
  };
}[PresentationKind];

/** Original-target reads, single atomic writes and current-session cache admission; never replays a mutation. */
export function usePresentation<Kind extends PresentationKind>(
  target: PresentationTarget<Kind>,
  enabled: boolean,
) {
  const authority = useSportingAuthority(
    target.kind === "division" ? "divisions" : "presentation",
  );
  const client = useQueryClient();
  const canRead = enabled && authority.enabled;
  const queries = createSportingAdministrationQueries({
    ...authority,
    enabled: canRead,
  });
  // The selected endpoint supplies the editor kind while the cache keeps the raw DTO.
  const readOptions: {
    [Resource in PresentationKind]: () => UseQueryOptions<
      PresentationDataByKind[Resource] | null,
      Error,
      Presentation | null
    >;
  } = {
    club: () => ({
      ...queries.clubPresentation(target.id),
      select: (data) => (data === null ? null : { kind: "club", data }),
    }),
    team: () => ({
      ...queries.teamPresentation(target.id),
      select: (data) => (data === null ? null : { kind: "team", data }),
    }),
    pool: () => ({
      ...queries.poolPresentation(target.id),
      select: (data) => (data === null ? null : { kind: "pool", data }),
    }),
    division: () => ({
      ...queries.division(target.id),
      select: (data) => (data === null ? null : { kind: "division", data }),
    }),
  };
  const options = readOptions[target.kind]();
  const { queryKey } = options;
  const query = useQuery(options);

  /** Invalidates the edited resource and affected projections after settlement. */
  function invalidateReads() {
    void client.invalidateQueries({ queryKey, exact: true });
    invalidateSportingReads(client);
    if (target.kind === "division") {
      invalidateDivisionCatalogue(client);
    }
  }

  let operationKey;
  if (target.kind === "club") {
    operationKey = getSetClubPresentationMutationKey();
  } else if (target.kind === "team") {
    operationKey = getSetTeamPresentationMutationKey();
  } else if (target.kind === "pool") {
    operationKey = getSetPoolPresentationMutationKey();
  } else {
    operationKey = getSetDivisionPresentationMutationKey();
  }
  const save = useMutation({
    mutationKey: [...queryKey, ...operationKey],
    mutationFn: async (values: PresentationValues): Promise<Presentation> => {
      const options = await authority.command("manageSportingPresentation");
      switch (target.kind) {
        case "club":
          return {
            kind: "club",
            data: await setClubPresentation(
              target.id,
              toClubPresentationBody(values),
              options,
            ),
          };
        case "team":
          return {
            kind: "team",
            data: await setTeamPresentation(
              target.id,
              toTeamPresentationBody(values),
              options,
            ),
          };
        case "pool":
          return {
            kind: "pool",
            data: await setPoolPresentation(
              target.id,
              toPoolPresentationBody(values),
              options,
            ),
          };
        case "division":
          return {
            kind: "division",
            data: await setDivisionPresentation(
              target.id,
              toDivisionBody(values),
              options,
            ),
          };
      }
    },
    onMutate: () => captureCurrentRead(client, queryKey),
    onSuccess: (accepted, _variables, isCurrent) => {
      if (isCurrent()) {
        client.setQueryData(queryKey, accepted.data);
      }
      if (target.kind === "division") {
        invalidateMappingReads(client);
      }
    },
    onSettled: afterAdministrationWrite(invalidateReads),
  });
  return { query, save };
}
