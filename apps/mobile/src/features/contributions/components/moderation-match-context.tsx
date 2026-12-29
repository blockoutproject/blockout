import { Pressable, StyleSheet, Text, View } from "react-native";
import { ArrowUpRight } from "lucide-react-native";
import { Link } from "expo-router";
import type { ReactNode } from "react";
import type { StreamModerationMatchResponse } from "../../../../.generated/schemas/index.zod";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import {
  MatchSurface,
  SportingLogo,
  DivisionPaint,
  divisionTextColor,
  formatSportingSchedule,
} from "@/features/sporting/match-consultation";
import { SportingMedia } from "@/features/sporting/media";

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
  const { colors, context } = useTheme();
  const division = match.pool.classification.division;
  const ribbonTextColor = division
    ? divisionTextColor(division.color)
    : context.onAction;
  const schedule = match.schedule
    ? formatSportingSchedule(match.schedule)
    : undefined;
  const scheduleSeparator = match.schedule?.instant ? " à " : "\n";
  return (
    <MatchSurface>
      <View
        style={[
          matchContextLayout.ribbon,
          { backgroundColor: division?.color ?? context.primary },
        ]}
      >
        {division ? (
          <>
            <DivisionPaint division={division} foreground={ribbonTextColor} />
            <SportingLogo kind="division" identity={division} />
          </>
        ) : (
          <SportingMedia identity={match.pool.pool} />
        )}
        <Text
          accessibilityLabel={match.pool.pool.name}
          numberOfLines={2}
          ellipsizeMode="tail"
          style={[
            tokens.typography.strong,
            { color: ribbonTextColor, flex: 1 },
          ]}
        >
          {match.pool.pool.name}
        </Text>
        {showMatchLink && match.publiclyViewable && (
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
              style={matchContextLayout.open}
            >
              <ArrowUpRight
                size={tokens.size.icon.md}
                color={ribbonTextColor}
              />
            </Pressable>
          </Link>
        )}
      </View>
      <View style={matchContextLayout.body}>
        <Text
          style={[tokens.typography.metadata, { color: colors.secondaryText }]}
        >
          {schedule
            ? `${schedule.date}${scheduleSeparator}${schedule.time}`
            : "Date indisponible"}
        </Text>
        {[
          { team: match.home, score: match.result?.homeSets },
          { team: match.away, score: match.result?.awaySets },
        ].map(({ team, score }) => (
          <View key={team.id} style={matchContextLayout.team}>
            <SportingLogo kind="team" identity={team} />
            <Text
              style={[
                tokens.typography.strong,
                { color: colors.text, flex: 1 },
              ]}
            >
              {team.name}
            </Text>
            {score !== undefined && (
              <Text style={[tokens.typography.heading, { color: colors.text }]}>
                {score}
              </Text>
            )}
          </View>
        ))}
        {!match.publiclyViewable && (
          <Text
            style={[
              tokens.typography.metadata,
              { color: colors.secondaryText },
            ]}
          >
            Match non consultable publiquement
          </Text>
        )}
        {children}
      </View>
    </MatchSurface>
  );
}

/** Keep the match placeholder aligned with the loaded moderation card. */
export const matchContextLayout = StyleSheet.create({
  ribbon: {
    paddingHorizontal: tokens.layout.surface.inset,
    paddingVertical: tokens.spacing.md,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.layout.surface.gap,
  },
  body: { padding: tokens.layout.surface.inset, gap: tokens.spacing.sm },
  team: { flexDirection: "row", alignItems: "center", gap: tokens.spacing.sm },
  open: {
    minWidth: tokens.touch.minimum,
    minHeight: tokens.touch.minimum,
    alignItems: "center",
    justifyContent: "center",
  },
});
