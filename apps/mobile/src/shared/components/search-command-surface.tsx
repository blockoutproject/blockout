import {
  GlassView,
  isGlassEffectAPIAvailable,
  isLiquidGlassAvailable,
} from "expo-glass-effect";
import { Platform, StyleSheet, View, type ViewProps } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useReduceTransparency } from "./use-reduce-transparency";

/** Search icon actions and Reset share a material inside the existing press target. */
export function SearchCommandSurface({ style, ...props }: Readonly<ViewProps>) {
  const { colors } = useTheme();
  const opaque = useReduceTransparency();
  if (
    Platform.OS === "ios" &&
    !opaque &&
    isLiquidGlassAvailable() &&
    isGlassEffectAPIAvailable()
  ) {
    return <GlassView {...props} isInteractive style={[styles.edge, style]} />;
  }
  return (
    <View
      {...props}
      style={[
        styles.edge,
        {
          backgroundColor: colors.surface,
          borderColor: colors.border,
        },
        style,
      ]}
    />
  );
}

const styles = StyleSheet.create({
  // Reserve the same inset while iOS resolves Reduce Transparency.
  edge: { borderWidth: tokens.border.thin, borderColor: "transparent" },
});
