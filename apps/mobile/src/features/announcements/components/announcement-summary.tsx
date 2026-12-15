import { ChevronRight } from "lucide-react-native";
import {
  Pressable,
  StyleSheet,
  Text,
  useWindowDimensions,
  View,
} from "react-native";
import type { AnnouncementImageResponse } from "../../../../.generated/schemas/index.zod";
import { actionState } from "@/shared/components/action";
import { controlOpacity } from "@/shared/components/control-styles";
import { LoadingIndicator } from "@/shared/components/loading-indicator";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { AnnouncementMedia } from "./announcement-card";

interface SummaryProps {
  label: string;
  details: string[];
  cover?: AnnouncementImageResponse;
  onPress?: () => void;
  disabled?: boolean;
  loading?: boolean;
}

export function AnnouncementSummary({
  label,
  details,
  cover,
  onPress,
  disabled,
  loading = false,
}: Readonly<SummaryProps>) {
  const { colors } = useTheme();
  const { width, fontScale } = useWindowDimensions();
  const stacked = width / fontScale <= tokens.layout.width.compact;
  const content = (
    <View style={[styles.content, stacked && styles.stacked]}>
      {cover && (
        <AnnouncementMedia
          image={cover}
          style={[styles.cover, { aspectRatio: cover.width / cover.height }]}
        />
      )}
      <View style={styles.copy}>
        <Text
          accessibilityRole={onPress ? undefined : "header"}
          style={[tokens.typography.headingSm, { color: colors.text }]}
        >
          {label}
        </Text>
        <Text
          style={[tokens.typography.metadata, { color: colors.secondaryText }]}
        >
          {details.join("\n")}
        </Text>
      </View>
    </View>
  );

  if (!onPress) {
    return <View style={styles.row}>{content}</View>;
  }
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={[label, ...details].join(", ")}
      onPress={onPress}
      {...actionState(disabled, loading)}
      style={({ pressed }) => [
        styles.row,
        { opacity: controlOpacity(disabled, pressed, loading) },
      ]}
    >
      {content}
      {loading ? (
        <LoadingIndicator color={colors.icon} />
      ) : (
        <ChevronRight
          accessible={false}
          size={tokens.size.icon.sm}
          color={colors.icon}
        />
      )}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  row: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    paddingVertical: tokens.spacing.md,
  },
  content: {
    flex: 1,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.md,
  },
  stacked: { flexDirection: "column", alignItems: "flex-start" },
  copy: { flexShrink: 1, gap: tokens.spacing.xs },
  cover: {
    width: 108,
    minHeight: tokens.size.media.profile,
    maxHeight: 136,
    borderRadius: tokens.media.radius.list,
  },
});
