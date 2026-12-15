import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  getRequestCollectionMutationKey,
  getSetCollectionActivityMutationKey,
  requestCollection,
  setCollectionActivity,
} from "../../../../.generated/mobile";
import {
  CollectionControlResponse,
  type CollectionControlListResponse,
  type SetCollectionActivityRequest,
} from "../../../../.generated/schemas/index.zod";
import { captureCurrentRead } from "@/shared/query/capture-current-read";
import { createCollectionQueries } from "./collection-queries";
import { useCollectionAuthority } from "./use-collection-season";

/** Reads the complete controls for exactly one season, or the two seasonless families. */
export function useCollectionControls(seasonId?: string) {
  const authority = useCollectionAuthority();
  const options = createCollectionQueries(authority).controls(seasonId);
  const query = useQuery(options);
  return { authority, query, queryKey: options.queryKey };
}

/** Direct commands update the accepted row in its complete scope projection. */
export function useCollectionControl(
  controlId: string,
  { authority, query, queryKey }: ReturnType<typeof useCollectionControls>,
) {
  const client = useQueryClient();

  const settlement = {
    onMutate: () => captureCurrentRead(client, queryKey),
    onSuccess(
      accepted: CollectionControlResponse,
      _body: unknown,
      isCurrent: () => boolean,
    ) {
      if (isCurrent()) {
        client.setQueryData<CollectionControlListResponse>(
          queryKey,
          (current) => {
            if (!current?.items.some((control) => control.id === controlId)) {
              return undefined;
            }
            return {
              ...current,
              items: current.items.map((control) =>
                control.id === controlId ? accepted : control,
              ),
            };
          },
        );
      }
      void client.invalidateQueries({ queryKey, exact: true });
    },
  };

  // The pending command belongs to one operator, while the control and its summary are shared.
  const commandKey = [...queryKey, controlId, authority.session.accountId];
  const activity = useMutation({
    mutationKey: [...commandKey, ...getSetCollectionActivityMutationKey()],
    mutationFn: async (body: SetCollectionActivityRequest) =>
      setCollectionActivity(
        controlId,
        body,
        await authority.command("manageCollection"),
      ),
    ...settlement,
  });
  const request = useMutation({
    mutationKey: [...commandKey, ...getRequestCollectionMutationKey()],
    // Orval's multi-success-status function supplies no decoder. Validate once at this consuming boundary.
    mutationFn: async () =>
      requestCollection(controlId, {
        ...(await authority.command("manageCollection")),
        schema: CollectionControlResponse,
      }),
    ...settlement,
  });
  return {
    authority,
    query,
    activity,
    request,
  };
}
