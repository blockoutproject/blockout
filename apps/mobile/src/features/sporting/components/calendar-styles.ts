import { StyleSheet } from "react-native";
import { tokens } from "@/shared/theme/tokens";

const { calendar } = tokens.sporting;
const edge = tokens.border.thin;

export const teamNameLines = 2;

/** The list already supplies the page's starting inset. All other gaps belong to the calendar. */
export const calendarStyles = StyleSheet.create({
  date: {
    alignSelf: "center",
    alignItems: "center",
    justifyContent: "center",
    maxWidth: "100%",
    minHeight: calendar.dateHeight,
    paddingHorizontal: tokens.spacing.lg - edge,
    borderRadius: tokens.radius.full,
    marginTop: tokens.spacing.compact - tokens.layout.content.start,
    marginBottom: tokens.spacing.compact,
  },
  groupPart: {
    borderLeftWidth: edge,
    borderRightWidth: edge,
  },
  groupStart: {
    borderTopWidth: edge,
    borderTopLeftRadius: calendar.poolRadius,
    borderTopRightRadius: calendar.poolRadius,
  },
  groupEnd: {
    borderBottomWidth: edge,
    borderBottomLeftRadius: calendar.poolRadius,
    borderBottomRightRadius: calendar.poolRadius,
    paddingBottom: tokens.spacing.sm - edge,
    marginBottom: calendar.poolGap,
  },
  poolHeading: {
    borderTopLeftRadius: calendar.poolRadius - edge,
    borderTopRightRadius: calendar.poolRadius - edge,
    overflow: "hidden",
    flexDirection: "row",
    alignItems: "center",
    gap: calendar.poolInset,
    paddingHorizontal: calendar.poolInset,
    paddingTop: calendar.poolInset - edge,
    paddingBottom: calendar.poolInset,
  },
  poolCopy: { flex: 1, gap: tokens.spacing.xs },
  poolName: { ...tokens.typography.heading, letterSpacing: -0.44 },
  matchCard: {
    overflow: "hidden",
    marginHorizontal: tokens.spacing.sm - edge,
    borderRadius: tokens.radius.lg,
  },
  // Independently positioned cells can round to opposite physical pixels.
  nextMatch: {
    marginTop: -edge,
    paddingTop: tokens.layout.list.gap + edge,
  },
  matchContent: {
    flexDirection: "row",
    alignItems: "center",
    paddingHorizontal: tokens.spacing.sm,
    paddingVertical: tokens.spacing.compact,
    gap: tokens.spacing.xs,
  },
  team: {
    flex: 1,
    alignSelf: "stretch",
    alignItems: "center",
    gap: tokens.spacing.tight,
  },
  teamName: {
    alignSelf: "stretch",
    minHeight: teamNameLines * tokens.typography.calendarTeam.lineHeight,
  },
});
