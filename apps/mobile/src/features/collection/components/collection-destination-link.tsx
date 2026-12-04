import { ChevronRight, type LucideIcon } from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import { Surface } from "@/shared/components/surface";
import { Skeleton } from "@/shared/components/skeleton";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** Navigation identity with an accessible action and decorative approved Lucide glyphs. */
export function CollectionDestinationLink({
  label,
  detail,
  icon: Icon,
  onPress,
}: Readonly<{
  label: string;
  detail?: string;
  icon: LucideIcon;
  onPress: () => void;
}>) {
  const { colors } = useTheme();
  return (
    <Pressable
      accessibilityRole="link"
      accessibilityLabel={detail ? `${label}, ${detail}` : label}
      onPress={onPress}
      style={({ pressed }) => ({
        opacity: pressed ? tokens.opacity.pressed : 1,
      })}
    >
      <Surface raised style={styles.link}>
        <Icon
          accessible={false}
          size={tokens.size.icon.lg}
          color={colors.icon}
        />
        <View style={styles.identity}>
          <Text style={[tokens.typography.strong, { color: colors.text }]}>
            {label}
          </Text>
          {detail && (
            <Text
              style={[
                tokens.typography.metadata,
                { color: colors.secondaryText },
              ]}
            >
              {detail}
            </Text>
          )}
        </View>
        <ChevronRight
          accessible={false}
          size={tokens.size.icon.md}
          color={colors.icon}
        />
      </Surface>
    </Pressable>
  );
}

/** Reserves the exact destination-card composition while the catalogue is loading. */
export function CollectionDestinationLinkSkeleton() {
  return (
    <Surface raised style={styles.link}>
      <Skeleton
        width={tokens.size.icon.lg}
        height={tokens.size.icon.lg}
        shape="rectangle"
      />
      <View style={styles.identity}>
        <TextSkeleton width={130} />
        <TextSkeleton role="metadata" />
      </View>
      <Skeleton width={tokens.size.icon.md} height={tokens.size.icon.md} />
    </Surface>
  );
}

const styles = StyleSheet.create({
  link: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.lg,
  },
  identity: { flex: 1, minWidth: 0, gap: tokens.spacing.xs },
});
