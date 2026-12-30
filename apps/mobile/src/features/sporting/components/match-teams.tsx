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
import { calendarStyles, teamNameLines } from "./calendar-styles";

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
  const compact = width / fontScale <= tokens.layout.width.compact;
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
          {linkTeams ? (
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
          ) : (
            <CalendarTeamName name={identity.name} color={colors.text} />
          )}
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
    <View style={[layout.matchContent, !linkTeams && compact && styles.tight]}>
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

const minimumScale = 0.7;

/** Android disables ellipsis during fitting. Measure one extra line at the floor to choose between them. */
function CalendarTeamName({
  name,
  color,
}: Readonly<{ name: string; color: string }>) {
  const [truncate, setTruncate] = useState(false);
  return (
    <>
      <Text
        aria-hidden
        numberOfLines={teamNameLines + 1}
        textBreakStrategy="simple"
        style={[styles.minimumName, styles.measure]}
        onTextLayout={({ nativeEvent }) =>
          setTruncate(nativeEvent.lines.length > teamNameLines)
        }
      >
        {name}
      </Text>
      <Text
        numberOfLines={teamNameLines}
        textBreakStrategy="simple"
        adjustsFontSizeToFit={!truncate}
        minimumFontScale={minimumScale}
        style={[
          truncate ? styles.minimumName : tokens.typography.calendarTeam,
          styles.name,
          { color },
        ]}
      >
        {name}
      </Text>
    </>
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
    flexGrow: 1,
    justifyContent: "center",
    alignSelf: "stretch",
    alignItems: "center",
    minHeight: 2 * tokens.typography.strong.lineHeight,
  },
});

const styles = StyleSheet.create({
  tight: { paddingHorizontal: tokens.spacing.xs },
  crest: { justifyContent: "center" },
  name: { textAlign: "center", flexShrink: 1 },
  minimumName: {
    ...tokens.typography.calendarTeam,
    fontSize: tokens.typography.calendarTeam.fontSize * minimumScale,
  },
  measure: { position: "absolute", left: 0, right: 0, opacity: 0 },
});
