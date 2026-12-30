import { CircleAlert } from "lucide-react-native";
import { StyleSheet, Text, View, useWindowDimensions } from "react-native";
import type { MatchSummaryResponse } from "../../../../.generated/schemas/index.zod";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { divisionTextColor } from "../presentation";
import { SportingLink } from "../link";
import { matchScoreLabel, matchStatusLabel } from "../model/match-presentation";
import { formatSportingTime } from "../model/sporting-time";
import { ScorePair, scoreBadgeStyle } from "./score-pair";
import { CalendarTeam } from "./calendar-team";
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
  const score = matchScoreLabel(result);
  const qualified =
    result?.state === "provisional" || result?.state === "unconfirmed";
  const status = qualified
    ? matchStatusLabel(match) +
      (completed ? " - Résultat définitif indisponible" : "")
    : undefined;
  const primary =
    score ??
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
  const { fontScale } = useWindowDimensions();
  const backgroundColor =
    match.pool.classification.division?.color ?? colors.inverse;
  const color = divisionTextColor(backgroundColor);
  const { score, value, status, extra, label, missing } = matchDetails(
    match,
    displayTimeZone,
  );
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
          <Text
            style={[
              tokens.typography.metadata,
              styles.center,
              { color: colors.onInverse },
            ]}
          >
            {status}
          </Text>
        </View>
      )}
      <View style={calendarStyles.matchContent}>
        <CalendarTeam identity={match.home} />
        <View
          style={[
            scoreBadgeStyle,
            !score && styles.textBadge,
            missing && { width: calendar.statusWidth * fontScale },
            { backgroundColor, boxShadow: colors.scoreShadow },
          ]}
        >
          {score ? (
            <ScorePair
              home={match.result?.homeSets}
              away={match.result?.awaySets}
              color={color}
            />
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
        <CalendarTeam identity={match.away} />
      </View>
      {extra && (
        <Text style={[styles.special, { color: colors.secondaryText }]}>
          {extra}
        </Text>
      )}
    </SportingLink>
  );
}

const styles = StyleSheet.create({
  status: {
    flexDirection: "row",
    gap: tokens.spacing.tight,
    justifyContent: "center",
    alignItems: "center",
    minHeight: calendar.statusHeight,
    padding: tokens.spacing.xs,
  },
  textBadge: { maxWidth: "44%" },
  center: { textAlign: "center", flexShrink: 1 },
  time: { ...tokens.typography.section, letterSpacing: -0.17 },
  special: {
    ...tokens.typography.metadata,
    textAlign: "center",
    paddingBottom: tokens.spacing.sm,
  },
});
