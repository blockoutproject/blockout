import {
  actionColorStops,
  actionSurface,
  contextualActionPaint,
  controlOpacity,
  neutralActionSurface,
} from "./control-styles";
import type { LucideIcon } from "lucide-react-native";
import {
  Pressable,
  StyleSheet,
  Text,
  View,
  type PressableProps,
} from "react-native";
import { type Theme, useTheme } from "@/shared/theme/theme-provider";
import { solidForeground } from "@/shared/theme/solid-foreground";
import { neutralContext, tokens } from "@/shared/theme/tokens";
import { LoadingIndicator } from "./loading-indicator";

/** Shared action: callers own effects, busy/selected state, contextual accent and the full accessible label. */
export interface ButtonProps {
  label: string;
  onPress: PressableProps["onPress"];
  disabled?: boolean;
  loading?: boolean;
  fullWidth?: boolean;
  /** A primary action inside a raised card can sit flush with its content. */
  elevated?: boolean;
  /** A full-width action may place its glyph opposite its leading label. */
  contentAlignment?: "center" | "space-between";
  /** Compact visuals retain a separate, non-overlapping native touch target. */
  size?: "regular" | "compact";
  /** Selected state is announced independently of the label, colour and busy state. */
  selected?: boolean;
  accessibilityLabel?: string;
  accessibilityHint?: string;
  /** Destination openings use link semantics; commands retain the default button role. */
  accessibilityRole?: "button" | "link";
  /** Effective accent for a contextual action. */
  contextColor?: string;
  /** Three qualified authored primary-action stops; null/absence uses the primary-to-8%-darker default. */
  contextGradient?: readonly string[] | null;
  variant?: "primary" | "inverse" | "success" | "destructive" | "secondary";
  /** Decorative trailing glyph from the library; busy state replaces it with the shared indicator. */
  trailingIcon?: LucideIcon;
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
  elevated = true,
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
  const theme = useTheme();
  const { context, scheme } = theme;
  const { foreground, surface } = buttonPaints(variant, theme, {
    contextColor,
    contextGradient,
  });
  const contextualPrimary = variant === "primary" && contextColor !== undefined;
  const shadow = contextualPrimary
    ? scheme === "dark"
      ? "#00000033"
      : `${contextColor}1A`
    : context.shadow;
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
      accessibilityState={{
        disabled: disabled || loading,
        busy: loading,
        selected,
      }}
      disabled={disabled || loading}
      onPress={onPress}
      style={[
        fullWidth ? styles.container : styles.content,
        size === "compact" && styles.compactTarget,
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
              opacity: controlOpacity(disabled, pressed),
              boxShadow:
                !elevated || disabled || pressed || variant !== "primary"
                  ? []
                  : [
                      {
                        offsetX: tokens.elevation.offsetX,
                        offsetY: tokens.elevation.offsetY,
                        blurRadius: tokens.elevation.blur,
                        color: shadow,
                      },
                    ],
            },
          ]}
        >
          {LeadingIcon && icon}
          <Text
            style={[
              styles.label,
              { color: foreground, opacity: loading && !Icon ? 0 : 1 },
            ]}
            numberOfLines={2}
            ellipsizeMode="tail"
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

function buttonPaints(
  variant: NonNullable<ButtonProps["variant"]>,
  { context, colors, scheme }: Theme,
  {
    contextColor,
    contextGradient,
  }: Pick<ButtonProps, "contextColor" | "contextGradient">,
) {
  switch (variant) {
    case "primary":
      return contextColor
        ? contextualActionPaint(contextColor, contextGradient ?? undefined)
        : {
            foreground: context.onAction,
            surface: actionSurface(context.actionStart, [
              context.actionStart,
              context.actionEnd,
            ]),
          };
    case "success":
      return {
        foreground: colors.onSuccessAction,
        surface: actionSurface(colors.successAction, [
          colors.successAction,
          colors.successActionEnd,
        ]),
      };
    case "destructive":
      return {
        foreground: colors.onDangerAction,
        surface: actionSurface(colors.dangerAction, [
          colors.dangerAction,
          colors.dangerActionEnd,
        ]),
      };
    case "inverse": {
      if (!contextColor) {
        return {
          foreground: colors.onInverse,
          surface: actionSurface(colors.inverse, [
            colors.inverse,
            neutralContext[scheme].actionEnd,
          ]),
        };
      }
      const ink = solidForeground(contextColor);
      return {
        foreground: ink,
        surface: actionSurface(
          contextColor,
          actionColorStops(contextColor, ink === "#000000"),
        ),
      };
    }
    case "secondary":
      return {
        foreground: contextColor ?? colors.text,
        surface: neutralActionSurface(colors),
      };
  }
}

const styles = StyleSheet.create({
  compactTarget: {
    minHeight: tokens.touch.minimum,
    justifyContent: "center",
  },
  compact: {
    minHeight: tokens.size.control.compact,
    paddingHorizontal: tokens.spacing.md,
    paddingVertical: tokens.spacing.sm,
  },
  compactOutline: {
    // Account for the inset border within the compact visual height.
    paddingHorizontal: tokens.spacing.md - tokens.border.thin,
    paddingVertical: tokens.spacing.sm - tokens.border.thin,
  },
  action: {
    minHeight: tokens.size.control.default,
    paddingHorizontal: tokens.spacing.lg,
    paddingVertical: tokens.spacing.sm,
    borderRadius: tokens.radius.full,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
    gap: tokens.spacing.sm,
  },
  container: { alignSelf: "stretch" },
  content: { alignSelf: "flex-start", maxWidth: "100%" },
  label: { ...tokens.typography.strong, flexShrink: 1, textAlign: "center" },
});
