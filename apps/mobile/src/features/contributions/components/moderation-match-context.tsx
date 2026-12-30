import { Pressable, StyleSheet, Text } from "react-native";
import { ArrowUpRight } from "lucide-react-native";
import { Link } from "expo-router";
import type { ReactNode } from "react";
import type { StreamModerationMatchResponse } from "../../../../.generated/schemas/index.zod";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { MatchContext } from "@/features/sporting/match-consultation";

/** Retained private context preserves unknown date and independent public viewability. */
export interface ModerationMatchContextProps {
  match: StreamModerationMatchResponse;
  /** Queue cards already open their private detail through one enclosing link. */
  showMatchLink?: boolean;
  children?: ReactNode;
}

/** Uses F03 identities and nominal media slots without fabricating a division or public dated-match wrapper. */
export function ModerationMatchContext({
  match,
  showMatchLink = true,
  children,
}: Readonly<ModerationMatchContextProps>) {
  const { colors } = useTheme();
  return (
    <MatchContext
      match={match}
      showDate
      action={
        showMatchLink &&
        match.publiclyViewable && (
          <Link
            href={{
              pathname: "/matches/[matchId]",
              params: { matchId: match.id },
            }}
            asChild
          >
            <Pressable
              accessibilityRole="link"
              accessibilityLabel="Voir le match"
              style={styles.open}
            >
              <ArrowUpRight size={tokens.size.icon.md} color={colors.text} />
            </Pressable>
          </Link>
        )
      }
    >
      {!match.publiclyViewable && (
        <Text
          style={[tokens.typography.metadata, { color: colors.secondaryText }]}
        >
          Match non consultable publiquement
        </Text>
      )}
      {children}
    </MatchContext>
  );
}

const styles = StyleSheet.create({
  open: {
    minWidth: tokens.touch.minimum,
    minHeight: tokens.touch.minimum,
    alignItems: "center",
    justifyContent: "center",
  },
});
