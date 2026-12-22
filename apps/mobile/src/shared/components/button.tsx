import { actionState, type LabeledActionProps } from "./action";
import {
  buttonPaint,
  compactTarget,
  controlOpacity,
  searchRipple,
  searchTarget,
  type ButtonVariant,
} from "./control-styles";
import type { LucideIcon } from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { LoadingIndicator } from "./loading-indicator";
import { SearchCommandSurface } from "./search-command-surface";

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
  /** Search uses a neutral secondary surface and a solid primary action. */
  surface?: "search";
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
  surface,
  trailingIcon: TrailingIcon,
  leadingIcon: LeadingIcon,
}: Readonly<ButtonProps>) {
  const { colors } = useTheme();
  const search = surface === "search";
  const Face = search && variant === "secondary" ? SearchCommandSurface : View;
  const { foreground, surface: finish } = buttonPaint(
    variant,
    colors,
    contextColor,
    contextGradient,
    surface,
  );
  const compact = size === "compact";
  const width = fullWidth ? styles.container : styles.content;
  const { actions } = tokens.layout;
  const inset = search
    ? tokens.spacing["2xl"]
    : compact
      ? actions.compactInset
      : actions.inset;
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
      android_ripple={search ? searchRipple : undefined}
      style={[width, compact && compactTarget, search && searchTarget]}
    >
      <Face
        // Keep the label's native parent stable during opacity changes and screen removal.
        collapsable={false}
        style={[
          styles.action,
          width,
          {
            minHeight: compact
              ? tokens.size.control.compact
              : tokens.size.control.default,
            paddingHorizontal: inset,
            paddingVertical: actions.verticalInset,
            justifyContent: contentAlignment,
          },
          finish,
          { opacity: controlOpacity(disabled, loading) },
        ]}
      >
        {LeadingIcon && icon}
        <Text
          style={[
            styles.label,
            search && styles.searchLabel,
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
      </Face>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  action: {
    borderRadius: tokens.layout.actions.radius,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.layout.actions.iconGap,
  },
  container: { alignSelf: "stretch" },
  content: { alignSelf: "flex-start", maxWidth: "100%" },
  searchLabel: {
    ...tokens.typography.headingSm,
    fontFamily: tokens.typography.body.fontFamily,
  },
  label: { ...tokens.typography.strong, flexShrink: 1, textAlign: "center" },
});
