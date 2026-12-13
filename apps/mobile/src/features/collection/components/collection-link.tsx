import { ChevronRight } from "lucide-react-native";
import { StyleSheet } from "react-native";
import { TextAction } from "@/shared/components/text-action";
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

const styles = StyleSheet.create({
  link: { gap: tokens.spacing.sm },
  trailing: { marginLeft: "auto" },
});
