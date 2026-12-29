import { useLocalSearchParams } from "expo-router";
import { MatchDocumentReader } from "@/features/sporting/components/match-document-reader";

/** Only an eligible document from the current Match read can start a download. */
export default function MatchDocumentRoute() {
  const { matchId, kind } = useLocalSearchParams<{
    matchId: string;
    kind: string;
  }>();
  return <MatchDocumentReader matchId={matchId} kind={kind} />;
}
