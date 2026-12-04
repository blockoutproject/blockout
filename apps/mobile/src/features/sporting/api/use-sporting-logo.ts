import { useQuery, type QueryFunctionContext } from "@tanstack/react-query";
import type { SportingIdentityResponse } from "../../../../.generated/schemas/index.zod";
import { useOrdinaryRequest } from "@/features/access/ordinary-request";
import { apiFetch, resolveBackendUrl } from "@/shared/api/api-fetch";
import { binaryImagePreview } from "@/shared/api/binary-image-preview";
import { consultationOpeningPolicy } from "./consultation-queries";
import { useConsultationQueries } from "./use-consultation-queries";

/**
 * A versioned crest with a halo shares one in-memory read between both native renderers.
 * Ordinary logos load directly in Expo Image; maintenance bypass keeps its credentialed read.
 * Observing a refused resource withdraws its artwork without initiating a detail read.
 */
export function useSportingLogo(
  identity: SportingIdentityResponse,
  kind: "club" | "team" | "division",
  withDecoration = false,
) {
  const { admitted, bypass, request } = useOrdinaryRequest();
  const queries = useConsultationQueries();
  const options = queries[`${kind}Logo`](identity.id);
  const detail = kind === "division" ? options : queries[kind](identity.id);
  const resource = useQuery<unknown>({
    queryKey: detail.queryKey,
    queryFn: detail.queryFn,
    enabled: false,
    subscribed: !!identity.logoUrl,
  });
  const withdrawn = resource.isError && resource.data === undefined;
  const logoUrl = withdrawn ? undefined : identity.logoUrl;
  const publicUrl = logoUrl && !bypass ? resolveBackendUrl(logoUrl) : undefined;
  const cacheInMemory = publicUrl?.searchParams.has("v") ?? false;
  const decoratedUrl =
    withDecoration && cacheInMemory ? publicUrl?.href : undefined;
  const directUrl = decoratedUrl ? undefined : publicUrl?.href;
  const readBytes = admitted && (!!decoratedUrl || (!!logoUrl && !!bypass));
  const binary = useQuery({
    ...(decoratedUrl
      ? {
          queryKey: ["public-sporting-artwork", decoratedUrl],
          staleTime: Infinity,
          retry: false,
          queryFn: async ({ signal }: QueryFunctionContext) =>
            binaryImagePreview(
              await apiFetch<Blob>(
                decoratedUrl,
                request({ responseType: "blob", signal }),
              ),
              signal,
            ),
        }
      : { ...options, ...consultationOpeningPolicy }),
    enabled: readBytes,
    subscribed: readBytes,
  });
  const invalidPublicUrl = !!logoUrl && !bypass && !publicUrl;
  return {
    uri: readBytes ? binary.data : directUrl,
    cacheInMemory,
    loading: readBytes && binary.isPending,
    error: withdrawn || invalidPublicUrl || (readBytes && binary.isError),
  };
}
