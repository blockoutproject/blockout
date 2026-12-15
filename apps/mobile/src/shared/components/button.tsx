import { actionState, type LabeledActionProps } from "./action";
import {
  buttonPaint,
  compactTarget,
  controlOpacity,
  type ButtonVariant,
} from "./control-styles";
import type { LucideIcon } from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { LoadingIndicator } from "./loading-indicator";

export interface ButtonProps extends LabeledActionProps {
  fullWidth?: boolean;
  /** A full-width action may place its glyph opposite its leading label. */
  contentAlignment?: "center" | "space-between";
  /** Selected state is announced independently of the label, colour and busy state. */
  selected?: boolean;
  /** Effective accent for a contextual action. */
  contextColor?: string;
  /** Three qualified authored primary-action stops; null/absence uses the primary-to-8%-darker default. */
  contextGradient?: readonly string[] | null;
  variant?: ButtonVariant;
  /** Compact actions use this leading slot; when supplied it takes precedence over trailingIcon. */
  leadingIcon?: LucideIcon;
}

/** Presents approved action variants with source-owned paints and native unavailable states. */
export function Button({
  label,
  onPress,
  disabled = false,
  loading = false,
  fullWidth = false,
  contentAlignment = "center",
  size = "regular",
  selected,
  accessibilityLabel = label,
  accessibilityHint,
  accessibilityRole = "button",
  contextColor,
  contextGradient,
  variant = "primary",
  trailingIcon: TrailingIcon,
  leadingIcon: LeadingIcon,
}: Readonly<ButtonProps>) {
  const { colors } = useTheme();
  const { foreground, surface } = buttonPaint(
    variant,
    colors,
    contextColor,
    contextGradient,
  );
  const Icon = LeadingIcon ?? TrailingIcon;
  const icon =
    Icon &&
    (loading ? (
      <LoadingIndicator color={foreground} />
    ) : (
      <Icon accessible={false} size={tokens.size.icon.md} color={foreground} />
    ));
  return (
    <Pressable
      accessibilityRole={accessibilityRole}
      accessibilityLabel={accessibilityLabel}
      accessibilityHint={accessibilityHint}
      {...actionState(disabled || !onPress, loading, { selected })}
      onPress={onPress}
      style={[
        fullWidth ? styles.container : styles.content,
        size === "compact" && compactTarget,
      ]}
    >
      {({ pressed }) => (
        <View
          // Keep the label's native parent stable during opacity changes and screen removal.
          collapsable={false}
          style={[
            styles.action,
            fullWidth ? styles.container : styles.content,
            size === "compact" && styles.compact,
            size === "compact" &&
              variant === "secondary" &&
              styles.compactOutline,
            surface,
            {
              justifyContent: contentAlignment,
              opacity: controlOpacity(disabled, pressed, loading),
            },
          ]}
        >
          {LeadingIcon && icon}
          <Text
            style={[
              styles.label,
              { color: foreground, opacity: loading && !Icon ? 0 : 1 },
            ]}
          >
            {label}
          </Text>
          {!LeadingIcon && icon}
          {loading && !Icon && (
            <LoadingIndicator
              color={foreground}
              style={StyleSheet.absoluteFill}
            />
          )}
        </View>
      )}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  compact: {
    minHeight: tokens.size.control.compact,
    paddingHorizontal: tokens.layout.actions.compactInset,
    paddingVertical: tokens.layout.actions.verticalInset,
  },
  compactOutline: {
    // Account for the inset border within the compact visual height.
    paddingHorizontal: tokens.layout.actions.compactInset - tokens.border.thin,
    paddingVertical: tokens.layout.actions.verticalInset - tokens.border.thin,
  },
  action: {
    minHeight: tokens.size.control.default,
    paddingHorizontal: tokens.layout.actions.inset,
    paddingVertical: tokens.layout.actions.verticalInset,
    borderRadius: tokens.layout.actions.radius,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.layout.actions.iconGap,
  },
  container: { alignSelf: "stretch" },
  content: { alignSelf: "flex-start", maxWidth: "100%" },
  label: { ...tokens.typography.strong, flexShrink: 1, textAlign: "center" },
});
