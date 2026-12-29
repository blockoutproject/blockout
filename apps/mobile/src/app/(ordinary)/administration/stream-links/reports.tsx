import { useLocalSearchParams } from "expo-router";
import { useAccountSession } from "@/features/accounts/current-account";
import { ModerationReportsScreen } from "@/features/contributions/screens/moderation-reports-screen";
import { useSupportOrigin } from "@/features/support";

/** Keeps each exact-version traversal separate while native Back restores its existing caller. */
export default function ModerationReportsRoute() {
  const { accountId } = useAccountSession();
  const { matchId, versionId } = useLocalSearchParams<{
    matchId: string;
    versionId: string;
  }>();
  useSupportOrigin({
    screen: "match",
    targetId: matchId,
    action: "moderation",
  });
  return (
    <ModerationReportsScreen
      key={`${accountId}:${matchId}/${versionId}`}
      matchId={matchId}
      versionId={versionId}
    />
  );
}
