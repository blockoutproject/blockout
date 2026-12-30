import { CircleAlert } from "lucide-react-native";
import { StyleSheet, Text, View, useWindowDimensions } from "react-native";
import type { MatchSummaryResponse } from "../../../../.generated/schemas/index.zod";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { divisionTextColor } from "../presentation";
import { SportingLink } from "../link";
import { matchStatusLabel } from "../model/match-presentation";
import { formatSportingTime } from "../model/sporting-time";
import { SportingLogo } from "./sporting-identity";
import { calendarStyles } from "./calendar-styles";

export interface CalendarMatchProps {
  match: MatchSummaryResponse;
  displayTimeZone: string;
  active: boolean;
}

const { calendar } = tokens.sporting;

/** Keep the server's result, including zero and official notation, ahead of any time. */
function matchDetails(match: MatchSummaryResponse, zone: string) {
  const { result, category, schedule } = match;
  const completed = category === "completed";
  const score =
    result?.homeSets !== undefined && result.awaySets !== undefined
      ? [result.homeSets, result.awaySets]
      : undefined;
  const qualified =
    result?.state === "provisional" || result?.state === "unconfirmed";
  const status = qualified
    ? matchStatusLabel(match) +
      (completed ? " - Résultat définitif indisponible" : "")
    : undefined;
  const primary =
    score?.join(" à ") ??
    result?.specialLabel ??
    (!completed && schedule.instant
      ? formatSportingTime(schedule.instant, zone)
      : undefined);
  const value =
    primary ?? (completed ? "Résultat indisponible" : "Heure à confirmer");
  const extra = score && result?.specialLabel;
  const label = [
    `Ouvrir le match ${match.home.name} - ${match.away.name}`,
    value,
    status,
    extra,
  ]
    .filter(Boolean)
    .join(", ");
  return {
    score,
    value,
    status,
    extra,
    label,
    missing: !primary,
  };
}

/** Both teams, the result and its qualification share one exact destination. */
export function CalendarMatch({
  match,
  displayTimeZone,
  active,
}: Readonly<CalendarMatchProps>) {
  const { colors } = useTheme();
  const { fontScale, width } = useWindowDimensions();
  const compact = width / fontScale <= tokens.layout.width.compact;
  const backgroundColor =
    match.pool.classification.division?.color ?? colors.inverse;
  const color = divisionTextColor(backgroundColor);
  const { score, value, status, extra, label, missing } = matchDetails(
    match,
    displayTimeZone,
  );
  const digit = [
    tokens.typography.score,
    { color, minWidth: calendar.scoreDigit * fontScale },
  ];
  return (
    <SportingLink
      kind="match"
      id={match.id}
      label={label}
      active={active}
      style={[calendarStyles.matchCard, { backgroundColor: colors.surface }]}
    >
      {status && (
        <View style={[styles.status, { backgroundColor: colors.inverse }]}>
          <CircleAlert
            accessible={false}
            size={tokens.size.icon.sm}
            color={colors.onInverse}
          />
          <Text style={[styles.note, { color: colors.onInverse }]}>
            {status}
          </Text>
        </View>
      )}
      <View style={[calendarStyles.matchContent, compact && styles.compact]}>
        <Team team={match.home} />
        <View
          style={[
            styles.badge,
            !score && styles.textBadge,
            compact && styles.compact,
            missing && { width: calendar.statusWidth * fontScale },
            { backgroundColor, boxShadow: colors.scoreShadow },
          ]}
        >
          {score ? (
            <>
              <Text style={digit}>{score[0]}</Text>
              <View style={[styles.separator, { backgroundColor: color }]} />
              <Text style={digit}>{score[1]}</Text>
            </>
          ) : (
            <Text
              android_hyphenationFrequency="normal"
              style={[
                missing ? tokens.typography.calendarStatus : styles.time,
                styles.center,
                { color },
              ]}
            >
              {value}
            </Text>
          )}
        </View>
        <Team team={match.away} />
      </View>
      {extra && (
        <Text style={[styles.special, { color: colors.secondaryText }]}>
          {extra}
        </Text>
      )}
    </SportingLink>
  );
}

function Team({ team }: Readonly<{ team: MatchSummaryResponse["home"] }>) {
  const { colors } = useTheme();
  return (
    <View style={calendarStyles.team}>
      <SportingLogo
        identity={team}
        kind="team"
        size={calendar.teamLogo}
        themedFallback
      />
      <View style={calendarStyles.teamName}>
        <Text
          android_hyphenationFrequency="full"
          textBreakStrategy="balanced"
          style={[
            tokens.typography.calendarTeam,
            styles.center,
            { color: colors.text },
          ]}
        >
          {team.name}
        </Text>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  status: {
    flexDirection: "row",
    gap: tokens.spacing.tight,
    alignItems: "center",
    minHeight: calendar.statusHeight,
    padding: tokens.spacing.xs,
  },
  note: { ...tokens.typography.strong, flexShrink: 1 },
  badge: {
    ...tokens.sporting.scoreCell,
    flexDirection: "row",
    gap: tokens.spacing.tight,
    minWidth: calendar.badgeWidth,
    minHeight: calendar.badgeHeight,
    paddingHorizontal: tokens.spacing.tight,
    paddingVertical: calendar.badgeVerticalInset,
  },
  textBadge: { maxWidth: "44%" },
  center: { textAlign: "center", flexShrink: 1 },
  compact: { paddingHorizontal: tokens.spacing.xs },
  time: { ...tokens.typography.section, letterSpacing: -0.17 },
  separator: { width: tokens.spacing.sm, height: tokens.border.thin },
  special: {
    ...tokens.typography.metadata,
    textAlign: "center",
    paddingBottom: tokens.spacing.sm,
  },
});
