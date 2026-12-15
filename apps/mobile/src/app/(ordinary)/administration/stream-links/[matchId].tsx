import { useLocalSearchParams } from "expo-router";
import { useAccountSession } from "@/features/accounts/current-account";
import { ModerationMatchScreen } from "@/features/contributions/screens/moderation-match-screen";

/** The current moderator and match own the draft, pending confirmation and decision feedback together. */
export default function ModerationMatchRoute() {
  const { matchId } = useLocalSearchParams<{ matchId: string }>();
  const { accountId } = useAccountSession();
  return (
    <ModerationMatchScreen key={`${accountId}:${matchId}`} matchId={matchId} />
  );
}
