import { StyleSheet, Text, View, useWindowDimensions } from "react-native";
import { tokens } from "@/shared/theme/tokens";

/** Equal digit slots keep the separator centered independently of the shape of either numeral. */
export function ScorePair({
  home,
  away,
  color,
  large,
}: Readonly<{ home?: number; away?: number; color: string; large?: boolean }>) {
  const { fontScale } = useWindowDimensions();
  const digit = [
    large ? tokens.typography.headingXl : tokens.typography.score,
    styles.center,
    {
      color,
      minWidth:
        (large
          ? tokens.sporting.match.digitWidth
          : tokens.sporting.calendar.scoreDigit) * fontScale,
    },
  ];
  return (
    <>
      <Text style={digit}>{home ?? "-"}</Text>
      <View style={[styles.separator, { backgroundColor: color }]} />
      <Text style={digit}>{away ?? "-"}</Text>
    </>
  );
}

/** Shared by calendars, the inbox and the collapsed match header. */
const calendar = tokens.sporting.calendar;

export const scoreBadgeStyle = {
  ...tokens.sporting.scoreCell,
  flexDirection: "row",
  gap: tokens.spacing.tight,
  minWidth: calendar.badgeWidth,
  minHeight: calendar.badgeHeight,
  paddingHorizontal: tokens.spacing.tight,
  paddingVertical: calendar.badgeVerticalInset,
} as const;

const styles = StyleSheet.create({
  center: { textAlign: "center" },
  separator: { width: tokens.spacing.sm, height: tokens.border.thin },
});
