import { CircleAlert } from "lucide-react-native";
import { StyleSheet, Text, View, useWindowDimensions } from "react-native";
import type { MatchSummaryResponse } from "../../../../.generated/schemas/index.zod";
import { appearanceColors, tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { divisionTextColor } from "../presentation";
import { SportingLink } from "../link";
import { formatSportingTime } from "../model/sporting-time";
import { matchStatusLabel } from "../model/match-presentation";
import { IdentityBadge, SportingLogo } from "./sporting-identity";
import {
  calendarLogo,
  calendarStyles,
  calendarTimeWidth,
  type CalendarPresentation,
} from "./calendar-styles";

/** Compact calendar row retains server classification and opens the exact encounter. */
export interface CalendarMatchProps {
  match: MatchSummaryResponse;
  displayTimeZone: string;
  presentation?: CalendarPresentation;
  /** Mounted native tabs retain their rows; only the active tab can continue an accepted opening. */
  active?: boolean;
}

/** Keep the same result qualification on Home and the detail calendars. */
function qualification(match: MatchSummaryResponse) {
  if (!match.result || match.result.state === "final") {
    return undefined;
  }
  const label = matchStatusLabel(match);
  return match.category === "completed"
    ? `${label} - Résultat définitif indisponible`
    : label;
}

export function CalendarMatch({
  match,
  displayTimeZone,
  presentation,
  active = true,
}: Readonly<CalendarMatchProps>) {
  const { colors, context } = useTheme();
  const { fontScale } = useWindowDimensions();
  const division = match.pool.classification.division;
  const result = match.result;
  const hasScore =
    result?.homeSets !== undefined && result.awaySets !== undefined;
  const instant = match.schedule.instant;
  const encounter = `${match.home.name} - ${match.away.name}`;
  const score = hasScore
    ? `${result.homeSets} à ${result.awaySets}`
    : undefined;
  const banner = qualification(match);
  const missing =
    match.category === "completed" && !result
      ? matchStatusLabel(match)
      : undefined;
  if (presentation === "home") {
    const value = hasScore
      ? `${result.homeSets} - ${result.awaySets}`
      : (result?.specialLabel ??
        missing ??
        (instant
          ? formatSportingTime(instant, displayTimeZone)
          : "Heure à confirmer"));
    const label = [`Ouvrir le match ${encounter}`, score ?? value, banner]
      .filter(Boolean)
      .join(", ");
    return (
      <SportingLink
        kind="match"
        id={match.id}
        label={label}
        active={active}
        style={[calendarStyles.homeCard, { backgroundColor: colors.surface }]}
      >
        {banner && <Text style={styles.banner}>{banner}</Text>}
        <View style={calendarStyles.faceOff}>
          <CalendarTeam team={match.home} />
          <View style={calendarStyles.center}>
            <IdentityBadge
              label={value}
              color={division?.color ?? colors.inverse}
              variant={missing || (!result && !instant) ? "fact" : "value"}
            />
          </View>
          <CalendarTeam team={match.away} />
        </View>
      </SportingLink>
    );
  }
  const accent = division?.color ?? context.primary;
  const foreground = division ? divisionTextColor(accent) : context.onAction;
  const time =
    !hasScore && instant
      ? formatSportingTime(instant, displayTimeZone)
      : undefined;
  const scoreOrTime = score ?? time ?? "Heure à définir";
  const status = banner ?? missing;
  const matchLabel = `Ouvrir le match ${encounter}, ${scoreOrTime}${status ? `, ${status}` : ""}${result?.specialLabel ? `, ${result.specialLabel}` : ""}`;
  return (
    <SportingLink
      kind="match"
      id={match.id}
      label={matchLabel}
      active={active}
      style={[calendarStyles.matchCard, colors.card.match]}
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
      <View style={calendarStyles.matchContent}>
        <View style={calendarStyles.matchTeams}>
          {[
            { team: match.home, score: result?.homeSets },
            { team: match.away, score: result?.awaySets },
          ].map(({ team, score }, index) => (
            <View
              key={team.id}
              style={[
                calendarStyles.matchTeam,
                index > 0 && {
                  borderTopWidth: tokens.border.thin,
                  borderColor: colors.border,
                },
              ]}
            >
              <View style={calendarStyles.teamIdentity}>
                <SportingLogo
                  identity={team}
                  kind="team"
                  size={tokens.size.media.match}
                />
                <Text style={[styles.name, { color: colors.text }]}>
                  {team.name}
                </Text>
              </View>
              {hasScore && (
                <View style={calendarStyles.scoreSlot}>
                  <View style={[styles.scoreCell, { backgroundColor: accent }]}>
                    <Text style={[styles.score, { color: foreground }]}>
                      {score}
                    </Text>
                  </View>
                </View>
              )}
            </View>
          ))}
        </View>
        {!hasScore && (
          <View
            style={[
              calendarStyles.matchTime,
              {
                backgroundColor: accent,
                width: calendarTimeWidth(fontScale),
              },
            ]}
          >
            <Text style={[styles.timeText, { color: foreground }]}>
              {time ?? "À définir"}
            </Text>
          </View>
        )}
      </View>
      {result?.specialLabel && (
        <Text style={[styles.special, { color: colors.secondaryText }]}>
          {result.specialLabel}
        </Text>
      )}
    </SportingLink>
  );
}

function CalendarTeam({
  team,
}: Readonly<{ team: MatchSummaryResponse["home"] }>) {
  const { colors, scheme } = useTheme();
  return (
    <View style={calendarStyles.side}>
      <View
        style={[
          styles.crest,
          {
            backgroundColor:
              scheme === "light" ? colors.subtle : colors.logoSurface,
          },
        ]}
      >
        <SportingLogo
          identity={team}
          kind="team"
          presentation="identity"
          size={tokens.size.media.match}
        />
      </View>
      <View style={calendarStyles.teamName}>
        <Text style={[styles.sideName, { color: colors.text }]}>
          {team.name}
        </Text>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  crest: {
    width: calendarLogo.team,
    height: calendarLogo.team,
    borderRadius: tokens.radius.full,
    alignItems: "center",
    justifyContent: "center",
  },
  banner: {
    backgroundColor: appearanceColors.light.surface,
    color: appearanceColors.light.text,
    ...tokens.typography.metadata,
    textAlign: "center",
    padding: tokens.spacing.tight,
  },
  sideName: {
    ...tokens.typography.strong,
    lineHeight: tokens.typography.label.lineHeight,
    textAlign: "center",
  },
  status: {
    flexDirection: "row",
    gap: tokens.spacing.tight,
    alignItems: "center",
    paddingHorizontal: tokens.spacing.sm,
    paddingVertical: tokens.spacing.tight,
  },
  note: { ...tokens.typography.metadata, flex: 1 },
  name: {
    ...tokens.typography.strong,
    flex: 1,
    minWidth: 0,
    textTransform: "uppercase",
  },
  scoreCell: {
    minWidth: tokens.sporting.scoreSize,
    minHeight: tokens.sporting.scoreSize,
    padding: tokens.spacing.xs,
    borderRadius: tokens.radius.sm,
    alignItems: "center",
    justifyContent: "center",
  },
  score: { ...tokens.typography.navigation, textAlign: "center" },
  timeText: { ...tokens.typography.strong, textAlign: "center" },
  special: { ...tokens.typography.metadata, padding: tokens.spacing.sm },
});
