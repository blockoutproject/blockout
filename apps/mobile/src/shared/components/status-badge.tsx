import {
  StyleSheet,
  Text,
  type StyleProp,
  type TextProps,
  type TextStyle,
} from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

export type StatusBadgeTone =
  "success" | "warning" | "strong-warning" | "error" | "neutral" | "info";

/** Renders text and its matching semantic paint for compact status labels. */
export function StatusBadge({
  label,
  tone,
  outlined = true,
  style,
  accessibilityHint,
  accessibilityLabel,
}: Readonly<
  {
    label: string;
    tone: StatusBadgeTone;
    outlined?: boolean;
    style?: StyleProp<TextStyle>;
  } & Pick<TextProps, "accessibilityHint" | "accessibilityLabel">
>) {
  const { colors } = useTheme();
  const paints = {
    success: [colors.onSuccessSubtle, colors.successSubtle],
    warning: [colors.warningOnSurface, colors.warningSubtle],
    "strong-warning": [colors.onWarning, colors.warning, true],
    error: [colors.error, colors.errorSubtle],
    neutral: [colors.secondaryText, colors.subtle],
    info: [colors.onInfo, colors.info, true],
  } as const;
  const [color, backgroundColor, solid] = paints[tone];
  const outline = solid ? backgroundColor : colors.border;
  return (
    <Text
      accessibilityHint={accessibilityHint}
      accessibilityLabel={accessibilityLabel}
      style={[
        styles.badge,
        {
          color,
          backgroundColor,
          borderColor: outlined ? outline : "transparent",
        },
        style,
      ]}
    >
      {label}
    </Text>
  );
}

const styles = StyleSheet.create({
  badge: {
    ...tokens.typography.metadata,
    flexShrink: 1,
    paddingHorizontal: tokens.spacing.sm,
    paddingVertical: tokens.spacing.optical,
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.badge,
    transform: tokens.slant,
  },
});
