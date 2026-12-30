import type { ReactNode } from "react";
import { StyleSheet, Text, View } from "react-native";
import type { MatchSummaryResponse } from "../../../../.generated/schemas/index.zod";
import { LogoSkeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import {
  formatSportingSchedule,
  formatSportingTime,
} from "../model/sporting-time";
import { SportingCrest, SportingLogo } from "./sporting-identity";

interface ContextProps {
  showDate?: boolean;
  children?: ReactNode;
}

type ContextMatch = Pick<
  MatchSummaryResponse,
  "pool" | "home" | "away" | "result"
> &
  Partial<Pick<MatchSummaryResponse, "schedule" | "category">>;

const { inline, match: matchLogo } = tokens.size.media;

function ContextCard({
  header,
  children,
  showDate,
}: Readonly<ContextProps & { header: ReactNode }>) {
  const { colors } = useTheme();
  return (
    <View
      style={[
        styles.card,
        { backgroundColor: colors.surface, borderColor: colors.border },
      ]}
    >
      <View
        style={[
          styles.header,
          showDate && styles.dated,
          { borderBottomColor: colors.border },
        ]}
      >
        {header}
      </View>
      <View style={[styles.body, showDate && styles.datedBody]}>
        {children}
      </View>
    </View>
  );
}

/** Public forms show the time. Private moderation keeps the date even when the match has no public destination. */
export function MatchContext({
  match,
  showDate,
  action,
  children,
  displayTimeZone,
}: Readonly<
  ContextProps & {
    match: ContextMatch;
    action?: ReactNode;
    displayTimeZone?: string;
  }
>) {
  const { colors } = useTheme();
  const { pool, schedule, result } = match;
  const date =
    showDate && schedule
      ? formatSportingSchedule(schedule, displayTimeZone)
      : undefined;
  const metadata = [
    tokens.typography.metadata,
    { color: colors.secondaryText },
  ];
  const qualified = result && result.state !== "final";
  return (
    <ContextCard
      showDate={showDate}
      header={
        <>
          <SportingCrest
            kind="pool"
            identity={pool.pool}
            division={pool.classification.division}
            size={tokens.size.media.row}
            themedFallback
          />
          <Text
            accessibilityRole="header"
            style={[
              styles.copy,
              tokens.typography.strong,
              { color: colors.text },
            ]}
          >
            {pool.pool.name}
          </Text>
          {!showDate && (
            <Text style={[metadata, styles.time]}>
              {formatSportingTime(schedule?.instant, displayTimeZone)}
            </Text>
          )}
          {action}
        </>
      }
    >
      {showDate && (
        <Text style={metadata}>
          {date
            ? `${date.date}${schedule?.instant ? " à " : "\n"}${date.time}`
            : "Date indisponible"}
        </Text>
      )}
      {[
        { team: match.home, score: result?.homeSets, side: "domicile" },
        { team: match.away, score: result?.awaySets, side: "extérieur" },
      ].map(({ team, score, side }) => (
        <View key={side} style={[styles.team, !showDate && styles.formTeam]}>
          <SportingLogo
            kind="team"
            identity={team}
            size={showDate ? inline : matchLogo}
            themedFallback
          />
          <Text
            style={[
              styles.copy,
              tokens.typography.strong,
              { color: colors.text },
            ]}
          >
            {team.name}
          </Text>
          {score !== undefined && (
            <Text
              accessibilityLabel={`Score ${side} : ${score}`}
              style={[tokens.typography.headingSm, { color: colors.text }]}
            >
              {score}
            </Text>
          )}
        </View>
      ))}
      {result?.specialLabel && (
        <Text style={metadata}>{result.specialLabel}</Text>
      )}
      {qualified && (
        <Text style={metadata}>
          {result.state === "provisional"
            ? "Résultat provisoire"
            : "Résultat non confirmé"}
          {match.category === "completed"
            ? " - Résultat définitif indisponible"
            : ""}
        </Text>
      )}
      {children}
    </ContextCard>
  );
}

export function MatchContextSkeleton({
  showDate,
  children,
}: Readonly<ContextProps>) {
  return (
    <ContextCard
      showDate={showDate}
      header={
        <>
          <LogoSkeleton size={tokens.size.media.row} />
          <View style={styles.copy}>
            <TextSkeleton width="85%" />
          </View>
          {!showDate && <TextSkeleton width="16%" role="metadata" />}
        </>
      }
    >
      {showDate && <TextSkeleton role="metadata" width="64%" />}
      {(["85%", "72%"] as const).map((width) => (
        <View key={width} style={[styles.team, !showDate && styles.formTeam]}>
          <LogoSkeleton size={showDate ? inline : matchLogo} />
          <View style={styles.copy}>
            <TextSkeleton width={width} />
          </View>
        </View>
      ))}
      {children}
    </ContextCard>
  );
}

const styles = StyleSheet.create({
  card: {
    borderRadius: tokens.radius.lg,
    borderWidth: tokens.border.thin,
    overflow: "hidden",
  },
  header: {
    flexDirection: "row",
    alignItems: "center",
    paddingLeft: tokens.spacing.md,
    paddingRight: tokens.layout.surface.inset,
    minHeight: tokens.size.media.row + 2 * tokens.spacing.compact,
    paddingVertical: tokens.spacing.sm,
    gap: tokens.layout.surface.gap,
    borderBottomWidth: tokens.border.thin,
  },
  dated: {
    minHeight: tokens.size.media.row + 2 * tokens.spacing.md,
    paddingRight: tokens.spacing.xs,
  },
  body: {
    paddingHorizontal: tokens.layout.surface.inset,
    paddingVertical: tokens.spacing.md,
    gap: tokens.spacing.sm,
  },
  datedBody: { paddingVertical: tokens.layout.surface.inset },
  team: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  formTeam: { minHeight: tokens.size.control.compact },
  copy: { flex: 1 },
  time: { maxWidth: "40%", textAlign: "right" },
});
