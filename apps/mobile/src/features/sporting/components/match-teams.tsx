import { useState, type ReactNode } from "react";
import {
  StyleSheet,
  Text,
  View,
  useWindowDimensions,
  type ViewProps,
} from "react-native";
import type {
  MatchSummaryResponse,
  SportingIdentityResponse,
} from "../../../../.generated/schemas/index.zod";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { SportingLink } from "../link";
import { SportingLogo } from "./sporting-identity";
import { calendarStyles } from "./calendar-styles";

/** A calendar card is one target. Match gives each team its own link around the same ordered pair. */
export function MatchTeams({
  match,
  linkTeams = false,
  badgeStyle,
  badgeLabel,
  children,
}: Readonly<{
  match: MatchSummaryResponse;
  linkTeams?: boolean;
  badgeStyle: ViewProps["style"];
  badgeLabel?: string;
  children: ReactNode;
}>) {
  const { colors } = useTheme();
  const { width, fontScale } = useWindowDimensions();
  const compact = width / fontScale < tokens.layout.width.compact;
  const { teamLogo, badgeWidth } = linkTeams
    ? tokens.sporting.match
    : tokens.sporting.calendar;
  const [badgeHeight, setBadgeHeight] = useState<number>(teamLogo);
  const layout = linkTeams ? matchTeamStyles : calendarStyles;
  // At enlarged sizes, share the space under the score between the two names.
  const inset = compact ? badgeWidth / 2 : 0;

  function team(identity: SportingIdentityResponse, home: boolean) {
    const content = (
      <>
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
        <View style={layout.teamName}>
          <Text
            android_hyphenationFrequency="full"
            textBreakStrategy="balanced"
            style={[
              linkTeams
                ? tokens.typography.strong
                : tokens.typography.calendarTeam,
              styles.name,
              { color: colors.text },
            ]}
          >
            {identity.name}
          </Text>
        </View>
      </>
    );
    return linkTeams ? (
      <SportingLink
        kind="team"
        id={identity.id}
        label={identity.name}
        style={layout.team}
      >
        {content}
      </SportingLink>
    ) : (
      <View style={layout.team}>{content}</View>
    );
  }

  return (
    <View
      style={[
        layout.matchContent,
        !linkTeams &&
          width / fontScale <= tokens.layout.width.compact &&
          styles.tight,
      ]}
    >
      {team(match.home, true)}
      <View
        accessible={!!badgeLabel}
        accessibilityLabel={badgeLabel}
        onLayout={
          compact
            ? ({ nativeEvent }) => setBadgeHeight(nativeEvent.layout.height)
            : undefined
        }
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
  team: calendarStyles.team,
  teamName: {
    ...calendarStyles.teamName,
    alignSelf: "stretch",
    alignItems: "center",
    minHeight: 2 * tokens.typography.strong.lineHeight,
  },
});

const styles = StyleSheet.create({
  tight: { paddingHorizontal: tokens.spacing.xs },
  crest: { justifyContent: "center" },
  name: { textAlign: "center", flexShrink: 1 },
});
