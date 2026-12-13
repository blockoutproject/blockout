import { ChevronRight } from "lucide-react-native";
import { StyleSheet, View, type DimensionValue } from "react-native";
import { Skeleton } from "@/shared/components/skeleton";
import { TextAction } from "@/shared/components/text-action";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";

export function CollectionLink({
  label,
  accessibilityHint,
  onPress,
  centered = false,
}: Readonly<{
  label: string;
  accessibilityHint?: string;
  onPress: () => void;
  centered?: boolean;
}>) {
  return (
    <TextAction
      accessibilityRole="link"
      label={label}
      accessibilityHint={accessibilityHint}
      onPress={onPress}
      trailingIcon={ChevronRight}
      size="compact"
      style={[styles.link, !centered && styles.trailing]}
    />
  );
}

/** Preserve the centered Bilan link's touch slot and chevron while its owner loads. */
export function CollectionLinkSkeleton({
  width,
}: Readonly<{ width: DimensionValue }>) {
  return (
    <View style={[styles.link, styles.slot]}>
      <TextSkeleton width={width} />
      <Skeleton width={tokens.size.icon.sm} height={tokens.size.icon.sm} />
    </View>
  );
}

const styles = StyleSheet.create({
  link: { gap: tokens.spacing.sm },
  trailing: { marginLeft: "auto" },
  slot: {
    minHeight: tokens.touch.minimum,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
  },
});
