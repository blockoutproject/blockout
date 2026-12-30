import { nativeApplicationVersion } from "expo-application";
import { useFonts } from "expo-font";
import { StyleSheet, Text, type TextProps } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

const handwrittenFamily = tokens.typography.version.fontFamily;
const versionFonts = {
  [handwrittenFamily]: require("../../../../assets/fonts/Caveat-SemiBold.ttf"),
};

/** Shares the version printed on Login and Profile from the installed native app. */
export function AppVersionLabel({
  onLayout,
  color,
}: Readonly<Pick<TextProps, "onLayout"> & { color?: string }>) {
  const { colors } = useTheme();
  const version = nativeApplicationVersion?.trim();
  const [handwritingLoaded] = useFonts(versionFonts);
  if (!version) {
    return null;
  }

  return (
    <Text
      onLayout={onLayout}
      style={[
        styles.label,
        !handwritingLoaded && {
          fontFamily: tokens.typography.metadata.fontFamily,
        },
        { color: color ?? colors.secondaryText },
      ]}
    >
      V{version}
    </Text>
  );
}

const styles = StyleSheet.create({
  label: { ...tokens.typography.version, textAlign: "center" },
});
