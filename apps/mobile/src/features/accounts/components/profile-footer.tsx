import { ArrowUpRight, createLucideIcon } from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { AppVersionLabel } from "./app-version-label";

// The installed icon set has no Instagram glyph; the public factory keeps Lucide's stroke defaults.
const Instagram = createLucideIcon({
  name: "instagram",
  size: 24,
  node: [
    [
      "rect",
      {
        x: "2",
        y: "2",
        width: "20",
        height: "20",
        rx: "5",
        ry: "5",
        key: "frame",
      },
    ],
    ["circle", { cx: "12", cy: "12", r: "4", key: "lens" }],
    ["path", { d: "M17.5 6.5h.01", key: "flash" }],
  ],
});

/** Only an explicit official destination enables the shortcut, independently of the installed version. */
export function ProfileFooter() {
  const { colors } = useTheme();
  const configured = process.env.EXPO_PUBLIC_INSTAGRAM_URL?.trim();
  const instagram =
    configured &&
    /^https:\/\/(?:www\.)?instagram\.com\/blockoutproject\/?$/i.test(configured)
      ? configured
      : undefined;
  const { open } = useNativeHandoff(instagram);
  const version = <AppVersionLabel style={{ color: colors.secondaryText }} />;
  if (!instagram) {
    return version;
  }
  return (
    <View style={styles.footer}>
      <Pressable
        accessibilityRole="link"
        accessibilityLabel="Instagram"
        onPress={open}
        style={({ pressed }) => [
          styles.link,
          pressed && { opacity: tokens.opacity.pressed },
        ]}
      >
        <Instagram
          accessible={false}
          color={colors.text}
          size={tokens.size.icon.lg}
        />
        <Text style={[styles.label, { color: colors.text }]}>Instagram</Text>
        <ArrowUpRight
          accessible={false}
          size={tokens.size.icon.entry}
          color={colors.text}
        />
      </Pressable>
      {version}
    </View>
  );
}

const styles = StyleSheet.create({
  footer: { alignItems: "center", gap: tokens.spacing.xs },
  link: {
    minHeight: tokens.touch.minimum,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.tight,
  },
  label: { ...tokens.typography.profileLink, flexShrink: 1 },
});
