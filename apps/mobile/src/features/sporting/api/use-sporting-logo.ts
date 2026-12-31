import { useQuery } from "@tanstack/react-query";
import type { SportingIdentityResponse } from "../../../../.generated/schemas/index.zod";
import { useOrdinaryRequest } from "@/features/access/ordinary-request";
import { resolveBackendUrl } from "@/shared/api/api-fetch";
import { imagePreviewState } from "@/shared/api/binary-image-preview";
import { consultationOpeningPolicy } from "./consultation-queries";
import { useConsultationQueries } from "./use-consultation-queries";

/**
 * Ordinary logos load directly in Expo Image; maintenance bypass keeps its credentialed read.
 * Observing a refused resource withdraws its artwork without initiating a detail read.
 */
export function useSportingLogo(
  identity: SportingIdentityResponse,
  kind: "club" | "team" | "division",
) {
  const { admitted, bypass } = useOrdinaryRequest();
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
  const readBytes = admitted && !!logoUrl && !!bypass;
  const binary = useQuery({
    ...options,
    ...consultationOpeningPolicy,
    enabled: readBytes,
    subscribed: readBytes,
  });
  if (readBytes) {
    return { ...imagePreviewState(binary), cacheInMemory };
  }
  return {
    uri: publicUrl?.href,
    cacheInMemory,
    error: withdrawn || (!!logoUrl && !bypass && !publicUrl),
  };
}
