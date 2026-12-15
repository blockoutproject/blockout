import { StyleSheet, View } from "react-native";
import type { SportingDivisionResponse } from "../../../../.generated/schemas/index.zod";
import { useTheme } from "@/shared/theme/theme-provider";
import { divisionGradient } from "../presentation";

/** Text ribbons provide their ink. Palette samples and artwork have none. */
export function DivisionPaint({
  division,
  foreground,
}: Readonly<{
  foreground?: string;
  division?: Pick<SportingDivisionResponse, "color" | "gradient">;
}>) {
  const { colors } = useTheme();
  const backgroundImage = division && divisionGradient(division, foreground);
  return (
    <View
      pointerEvents="none"
      accessible={false}
      style={[
        StyleSheet.absoluteFill,
        { backgroundColor: division?.color ?? colors.subtle, backgroundImage },
      ]}
    />
  );
}
