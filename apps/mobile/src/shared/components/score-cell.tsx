import { Text, useWindowDimensions, View } from "react-native";
import { solidForeground } from "@/shared/theme/solid-foreground";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

const cell = tokens.sporting.scoreCell;

/** A single passive score. The team or match owns navigation and the complete accessible result. */
export function ScoreCell({
  value,
  primary,
  outlined = false,
  accessibilityLabel,
}: Readonly<{
  value: number | undefined;
  primary: string;
  outlined?: boolean;
  accessibilityLabel?: string;
}>) {
  const { colors } = useTheme();
  return (
    <View
      style={[
        cell,
        outlined
          ? { borderWidth: tokens.border.thin, borderColor: primary }
          : { backgroundColor: primary, boxShadow: colors.scoreShadow },
      ]}
    >
      <Text
        accessibilityLabel={accessibilityLabel}
        style={[
          tokens.typography.score,
          { color: outlined ? colors.text : solidForeground(primary) },
        ]}
      >
        {value ?? "-"}
      </Text>
    </View>
  );
}

export function ScoreSkeleton() {
  const { colors } = useTheme();
  const { fontScale } = useWindowDimensions();
  return (
    <View
      accessible={false}
      style={[
        cell,
        {
          height:
            tokens.typography.score.lineHeight * fontScale + 2 * cell.padding,
          backgroundColor: colors.skeleton,
        },
      ]}
    />
  );
}
