import { ArrowUpRight, createLucideIcon } from "lucide-react-native";
import { EntryRow } from "@/shared/components/entry-row";
import { EntrySection } from "@/shared/components/entry-group";
import { useNativeHandoff } from "@/shared/native/use-native-handoff";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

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

/** Only a configured official profile enables the social section. */
export function ProfileSocialLinks() {
  const { colors } = useTheme();
  const configured = process.env.EXPO_PUBLIC_INSTAGRAM_URL?.trim();
  const instagram =
    configured &&
    /^https:\/\/(?:www\.)?instagram\.com\/blockoutproject\/?$/i.test(configured)
      ? configured
      : undefined;
  const { open } = useNativeHandoff(instagram);
  if (!instagram) {
    return null;
  }
  return (
    <EntrySection title="Réseaux sociaux">
      <EntryRow
        icon={Instagram}
        accessibilityRole="link"
        label="Instagram"
        onPress={open}
        trailing={
          <ArrowUpRight
            accessible={false}
            size={tokens.size.icon.sm}
            color={colors.icon}
          />
        }
      />
    </EntrySection>
  );
}
