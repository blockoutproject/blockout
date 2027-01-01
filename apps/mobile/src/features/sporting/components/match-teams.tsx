import { useState, type ReactNode } from "react";
import {
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
  type ViewProps,
} from "react-native";
import type { SharedValue } from "react-native-reanimated";
import type {
  MatchSummaryResponse,
  SportingIdentityResponse,
} from "../../../../.generated/schemas/index.zod";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { SportingLink } from "../link";
import { SportingLogo } from "./sporting-identity";
import { calendarStyles } from "./calendar-styles";

/** Badge coordinates are relative to the team row, which can move as the date wraps. */
export interface MatchBadgeLayout {
  rowTop: SharedValue<number>;
  bottom: SharedValue<number>;
}

/** Match gives each team its own link and enough room for the full name. */
export function MatchTeams({
  match,
  badgeStyle,
  badgeLabel,
  badgeLayout,
  children,
}: Readonly<{
  match: MatchSummaryResponse;
  badgeStyle: ViewProps["style"];
  badgeLabel: string;
  badgeLayout: MatchBadgeLayout;
  children: ReactNode;
}>) {
  const { colors } = useTheme();
  const { width, fontScale } = useWindowDimensions();
  const compact = width / fontScale <= tokens.layout.width.compact;
  const { teamLogo, badgeWidth } = tokens.sporting.match;
  const [badgeHeight, setBadgeHeight] = useState<number>(teamLogo);
  // At enlarged sizes, share the space under the score between the two names.
  const inset = compact ? badgeWidth / 2 : 0;

  function team(identity: SportingIdentityResponse, home: boolean) {
    return (
      <SportingLink
        kind="team"
        id={identity.id}
        label={identity.name}
        style={matchTeamStyles.team}
      >
        <View
          style={
            compact && [
              styles.crest,
              { height: Math.max(teamLogo, badgeHeight) },
              home ? { marginRight: inset } : { marginLeft: inset },
            ]
          }
        >
          <SportingLogo
            kind="team"
            identity={identity}
            size={teamLogo}
            themedFallback
          />
        </View>
        <View style={matchTeamStyles.teamName}>
          <Text
            android_hyphenationFrequency="full"
            textBreakStrategy="balanced"
            style={[
              tokens.typography.strong,
              styles.name,
              { color: colors.text },
            ]}
          >
            {identity.name}
          </Text>
        </View>
      </SportingLink>
    );
  }

  return (
    <View
      style={matchTeamStyles.matchContent}
      onLayout={({ nativeEvent }) =>
        badgeLayout.rowTop.set(nativeEvent.layout.y)
      }
    >
      {team(match.home, true)}
      <View
        accessible
        accessibilityLabel={badgeLabel}
        onLayout={({ nativeEvent }) => {
          const { y, height } = nativeEvent.layout;
          badgeLayout.bottom.set(y + height);
          if (compact) {
            setBadgeHeight(height);
          }
        }}
        style={[
          badgeStyle,
          compact && {
            alignSelf: "flex-start",
            zIndex: 1,
            marginHorizontal: -inset,
            marginTop: Math.max(0, (teamLogo - badgeHeight) / 2),
          },
        ]}
      >
        {children}
      </View>
      {team(match.away, false)}
    </View>
  );
}

export const matchTeamStyles = StyleSheet.create({
  matchContent: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  team: { ...calendarStyles.team, alignSelf: "stretch" },
  teamName: {
    flexGrow: 1,
    justifyContent: "center",
    alignSelf: "stretch",
    alignItems: "center",
    minHeight: 2 * tokens.typography.strong.lineHeight,
  },
});

const styles = StyleSheet.create({
  crest: { justifyContent: "center" },
  name: { textAlign: "center", flexShrink: 1 },
});
