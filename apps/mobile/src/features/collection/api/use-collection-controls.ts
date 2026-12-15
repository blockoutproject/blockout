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

  /** The target acknowledgment cannot turn a failed list read into a successful one. */
  function acceptResponse(accepted: CollectionControlResponse) {
    if (client.getQueryState(queryKey)?.status === "success") {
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
  }

  const activity = useMutation({
    mutationKey: [
      ...queryKey,
      controlId,
      ...getSetCollectionActivityMutationKey(),
    ],
    mutationFn: async (body: SetCollectionActivityRequest) =>
      setCollectionActivity(
        controlId,
        body,
        await authority.command("manageCollection"),
      ),
    onSuccess: acceptResponse,
  });
  const request = useMutation({
    mutationKey: [...queryKey, controlId, ...getRequestCollectionMutationKey()],
    // Orval's multi-success-status function supplies no decoder. Validate once at this consuming boundary.
    mutationFn: async () =>
      requestCollection(controlId, {
        ...(await authority.command("manageCollection")),
        schema: CollectionControlResponse,
      }),
    onSuccess: acceptResponse,
  });
  return {
    authority,
    query,
    activity,
    request,
  };
}
