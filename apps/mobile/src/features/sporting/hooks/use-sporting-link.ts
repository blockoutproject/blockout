import { createContext, useContext, useId } from "react";
import { useReportOrigin } from "@/features/support";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";

/** Only one of the stream, venue and calendar actions can supply a focused Match failure. */
export const MatchLinkContext = createContext<{
  matchId?: string;
  owner?: string;
  select(owner: string): void;
} | null>(null);

export function useSportingLink(
  destination?: string,
  isCurrent?: () => boolean,
) {
  const match = useContext(MatchLinkContext);
  const owner = useId();
  const handoff = useNativeHandoff(destination, isCurrent, () =>
    match?.select(owner),
  );
  useReportOrigin(
    match?.matchId && match.owner === owner && handoff.failed
      ? {
          screen: "match",
          targetType: "match",
          targetId: match.matchId,
          action: "link",
        }
      : undefined,
  );
  return handoff;
}
