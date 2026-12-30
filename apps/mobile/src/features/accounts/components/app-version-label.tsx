import { nativeApplicationVersion } from "expo-application";
import { StyleSheet, Text, type TextProps } from "react-native";
import { tokens } from "@/shared/theme/tokens";

/** Shares the installed version and label geometry across Login and Profile. */
export function AppVersionLabel({
  onLayout,
  style,
}: Readonly<Pick<TextProps, "onLayout" | "style">>) {
  const version = nativeApplicationVersion?.trim();
  return version ? (
    <Text onLayout={onLayout} style={[styles.label, style]}>
      V{version}
    </Text>
  ) : null;
}

const styles = StyleSheet.create({
  label: { ...tokens.typography.profileVersion, textAlign: "center" },
});
