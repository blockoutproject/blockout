import { StyleSheet, Text, useWindowDimensions, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

const medals = ["first", "second", "third"] as const;

/** The list and its placeholder keep space for a two-digit rank at the current text size. */
export function useStandingRankWidth() {
  const { fontScale } = useWindowDimensions();
  return tokens.sporting.standingsRankWidth * Math.max(1, fontScale);
}

/** Map and standings use the same ordinal in the full published sequence. */
export function StandingRank({
  rank,
  onCrest = false,
}: Readonly<{ rank: number; onCrest?: boolean }>) {
  const { colors } = useTheme();
  const width = useStandingRankWidth();
  const medal = medals[rank - 1];
  return (
    <View
      style={[
        styles.badge,
        onCrest ? styles.onCrest : { minWidth: width },
        { backgroundColor: medal ? colors.rank[medal] : colors.rank.neutral },
      ]}
    >
      <Text
        accessibilityLabel={`Rang ${rank}`}
        style={[
          onCrest ? tokens.typography.tab : tokens.typography.headingSm,
          { color: medal ? colors.rank[`${medal}Content`] : colors.text },
        ]}
      >
        {rank}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  badge: {
    minHeight: tokens.sporting.standingsRankHeight,
    paddingHorizontal: tokens.spacing.xs,
    alignItems: "center",
    justifyContent: "center",
    borderRadius: tokens.radius.sm,
    transform: tokens.slant,
  },
  onCrest: {
    position: "absolute",
    bottom: -tokens.spacing.xs,
    left: -tokens.spacing.tight,
    minWidth: tokens.sporting.mapRankWidth,
    minHeight: tokens.sporting.mapRankHeight,
    borderRadius: tokens.radius.badge,
  },
});
