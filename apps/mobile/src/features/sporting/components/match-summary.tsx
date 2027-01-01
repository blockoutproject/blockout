import { StyleSheet, Text, View } from "react-native";
import type {
  MatchSummaryResponse,
  SportingDivisionResponse,
} from "../../../../.generated/schemas/index.zod";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { LoadingGroup } from "@/shared/components/loading-group";
import { LogoSkeleton, Skeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { divisionTextColor } from "../presentation";
import { matchScoreLabel } from "../model/match-presentation";
import { formatSportingSchedule } from "../model/sporting-time";
import {
  MatchTeams,
  matchTeamStyles,
  type MatchBadgeLayout,
} from "./match-teams";
import { ScorePair } from "./score-pair";

const sizes = tokens.sporting.match;

export function DivisionBadge({
  division,
}: Readonly<{ division: SportingDivisionResponse }>) {
  return (
    <Text
      style={[
        styles.division,
        {
          backgroundColor: division.color,
          color: divisionTextColor(division.color),
        },
      ]}
    >
      {division.name}
    </Text>
  );
}

/** The local time occupies the center until a result replaces it. Only team identities navigate. */
export function MatchSummary({
  match,
  displayTimeZone,
  badgeLayout,
}: Readonly<{
  match: MatchSummaryResponse;
  displayTimeZone?: string;
  badgeLayout: MatchBadgeLayout;
}>) {
  const { colors } = useTheme();
  const { schedule, category, result } = match;
  const division = match.pool.classification.division;
  const backgroundColor = division?.color ?? colors.inverse;
  const color = divisionTextColor(backgroundColor);
  const { date, time } = formatSportingSchedule(schedule, displayTimeZone);
  const showTime = !result && category === "upcoming";
  const dateLine =
    !showTime && schedule.instant
      ? `${date} à ${time.replace(/h00$/, "h")}`
      : date;
  const { homeSets, awaySets, specialLabel } = result ?? {};
  const score = matchScoreLabel(result);
  const value = showTime ? time : !score && specialLabel;
  const incomplete =
    result && category === "completed" && result.state !== "final";
  return (
    <View style={styles.summary}>
      <View style={styles.context}>
        {division && <DivisionBadge division={division} />}
        <Text style={[styles.date, { color: colors.secondaryText }]}>
          {dateLine}
        </Text>
      </View>
      <MatchTeams
        match={match}
        badgeLayout={badgeLayout}
        badgeLabel={
          value || (score ? `Score : ${score}` : "Score indisponible")
        }
        badgeStyle={[
          styles.badge,
          { backgroundColor, boxShadow: colors.scoreShadow },
        ]}
      >
        {value ? (
          <Text
            style={[
              showTime && !schedule.instant
                ? tokens.typography.strong
                : tokens.typography.matchTime,
              styles.center,
              { color },
            ]}
          >
            {value}
          </Text>
        ) : (
          <ScorePair home={homeSets} away={awaySets} color={color} large />
        )}
      </MatchTeams>
      {specialLabel && score && (
        <Text style={[styles.note, { color: colors.text }]}>
          {specialLabel}
        </Text>
      )}
      {incomplete && (
        <Text style={[styles.note, { color: colors.text }]}>
          Résultat définitif indisponible
        </Text>
      )}
    </View>
  );
}

/** One pending announcement. Neither an optional broadcast nor a set count is assumed. */
export function MatchSummaryLoading() {
  const team = (
    <View style={matchTeamStyles.team}>
      <LogoSkeleton size={sizes.teamLogo} />
      <View style={matchTeamStyles.teamName}>
        <TextSkeleton width="84%" />
      </View>
    </View>
  );
  return (
    <LoadingGroup label="Chargement du match" style={styles.summary}>
      <View style={styles.context}>
        <Skeleton
          width="36%"
          height={tokens.typography.label.lineHeight + 2 * tokens.spacing.xs}
        />
        <TextSkeleton width="32%" role="metadata" />
      </View>
      <View style={matchTeamStyles.matchContent}>
        {team}
        <View style={styles.pending}>
          <Skeleton
            width={sizes.badgeWidth}
            height={sizes.badgeHeight}
            radius={tokens.radius.control}
          />
        </View>
        {team}
      </View>
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({
  summary: {
    paddingHorizontal: tokens.spacing.screen,
    paddingTop: tokens.spacing.md,
    paddingBottom: tokens.spacing.lg,
    gap: tokens.spacing.lg,
  },
  context: {
    flexDirection: "row",
    flexWrap: "wrap",
    alignItems: "center",
    justifyContent: "space-between",
    gap: tokens.spacing.sm,
  },
  division: {
    ...tokens.typography.label,
    alignSelf: "flex-start",
    maxWidth: "100%",
    paddingHorizontal: tokens.spacing.tight,
    paddingVertical: tokens.spacing.xs,
    borderRadius: tokens.radius.sm,
    overflow: "hidden",
    transform: tokens.slant,
  },
  date: {
    ...tokens.typography.metadata,
    marginLeft: "auto",
    textAlign: "right",
  },
  center: { textAlign: "center", flexShrink: 1 },
  badge: {
    ...tokens.sporting.scoreCell,
    flexDirection: "row",
    minHeight: sizes.badgeHeight,
    minWidth: sizes.badgeWidth,
    maxWidth: "46%",
    gap: tokens.spacing.tight,
    borderRadius: tokens.radius.control,
  },
  pending: { transform: tokens.slant },
  note: { ...tokens.typography.strong, textAlign: "center" },
});
