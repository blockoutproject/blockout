import { StyleSheet, View } from "react-native";
import { LoadingGroup } from "@/shared/components/loading-group";
import { LogoSkeleton, Skeleton } from "@/shared/components/skeleton";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { calendarStyles } from "./calendar-styles";

const { calendar } = tokens.sporting;

export function CalendarLoading({
  label = "Chargement des matchs",
}: Readonly<{ label?: string }>) {
  return (
    <LoadingGroup label={label}>
      <CalendarSkeleton />
    </LoadingGroup>
  );
}

/** Both tabs reserve one day, a pool heading and two fixtures, without optional banners. */
export function CalendarSkeleton() {
  const { colors } = useTheme();
  const surface = { backgroundColor: colors.surface };
  return (
    <View>
      <View style={[calendarStyles.date, colors.card.date, styles.date]}>
        <Skeleton width={118} height={13} />
      </View>
      <View
        style={[
          calendarStyles.groupPart,
          calendarStyles.groupStart,
          calendarStyles.groupEnd,
          styles.group,
          { backgroundColor: colors.neutralSelection },
        ]}
      >
        <View style={[calendarStyles.poolHeading, styles.heading]}>
          <View style={[styles.crest, surface]} />
          <View style={[calendarStyles.poolCopy, styles.copy]}>
            <View style={[styles.line, surface, { width: 143, height: 17 }]} />
            <View style={[styles.line, surface, { width: 119, height: 15 }]} />
            <View style={[styles.line, surface, { width: 91, height: 13 }]} />
          </View>
        </View>
        <View style={styles.matches}>
          {[0, 1].map((index) => (
            <View
              key={index}
              style={[
                calendarStyles.matchCard,
                calendarStyles.matchContent,
                surface,
              ]}
            >
              <TeamSkeleton />
              <View style={styles.badge}>
                <Skeleton width={54} height={28} />
              </View>
              <TeamSkeleton />
            </View>
          ))}
        </View>
      </View>
    </View>
  );
}

function TeamSkeleton() {
  return (
    <View style={calendarStyles.team}>
      <LogoSkeleton size={calendar.teamLogo} />
      <View style={[calendarStyles.teamName, styles.name]}>
        <Skeleton width={84} height={13} />
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  name: { alignItems: "center" },
  date: { width: 168 },
  group: { borderColor: "transparent" },
  heading: {
    paddingTop: tokens.spacing.xl - tokens.border.thin,
    paddingBottom: tokens.spacing.xl,
  },
  crest: {
    width: calendar.poolLogo,
    height: calendar.poolLogo,
    borderRadius: tokens.radius.full,
  },
  copy: { gap: 9 },
  line: { maxWidth: "100%", borderRadius: tokens.radius.badge },
  matches: { gap: tokens.layout.list.gap },
  badge: {
    width: calendar.badgeWidth,
    alignItems: "center",
    transform: tokens.slant,
  },
});
