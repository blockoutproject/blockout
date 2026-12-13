import {
  Pressable,
  StyleSheet,
  Text,
  type PressableProps,
  type StyleProp,
  type ViewStyle,
} from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import type { ButtonProps } from "./button";
import { controlOpacity } from "./control-styles";
import { LoadingIndicator } from "./loading-indicator";

interface TextActionProps extends Pick<
  ButtonProps,
  | "label"
  | "accessibilityLabel"
  | "accessibilityRole"
  | "size"
  | "accessibilityHint"
  | "onPress"
  | "loading"
  | "disabled"
  | "trailingIcon"
> {
  tone?: "plain" | "muted" | "destructive";
  underlined?: boolean;
  typography?: "strong" | "body" | "label" | "metadata";
  style?: StyleProp<ViewStyle>;
  accessibilityLiveRegion?: PressableProps["accessibilityLiveRegion"];
  numberOfLines?: number;
}

/** Unfilled command retaining its label geometry while its own operation is pending. */
export function TextAction({
  label,
  accessibilityLabel = label,
  disabled = false,
  loading = false,
  tone = "plain",
  underlined = tone === "destructive",
  size = "regular",
  accessibilityRole = "button",
  typography = "strong",
  style,
  trailingIcon: TrailingIcon,
  numberOfLines,
  ...props
}: Readonly<TextActionProps>) {
  const { colors } = useTheme();
  const color =
    tone === "destructive"
      ? colors.error
      : tone === "muted"
        ? colors.secondaryText
        : colors.text;
  const unavailable = disabled || loading;
  return (
    <Pressable
      {...props}
      accessibilityRole={accessibilityRole}
      accessibilityLabel={accessibilityLabel}
      accessibilityState={{ disabled: unavailable, busy: loading }}
      disabled={unavailable}
      style={({ pressed }) => [
        styles.action,
        size === "compact" && styles.compact,
        style,
        { opacity: controlOpacity(disabled, pressed, loading) },
      ]}
    >
      <Text
        numberOfLines={numberOfLines}
        style={[
          styles.label,
          tokens.typography[typography],
          underlined && styles.underline,
          { color, opacity: loading ? 0 : 1 },
        ]}
      >
        {label}
      </Text>
      {TrailingIcon && (
        <TrailingIcon
          accessible={false}
          color={colors.icon}
          size={tokens.size.icon.sm}
          opacity={loading ? 0 : 1}
        />
      )}
      {loading && (
        <LoadingIndicator color={color} style={StyleSheet.absoluteFill} />
      )}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  action: {
    minWidth: tokens.touch.minimum,
    minHeight: tokens.size.control.default,
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "center",
    gap: tokens.spacing.xs,
  },
  compact: { minHeight: tokens.touch.minimum },
  label: { flexShrink: 1, textAlign: "center" },
  underline: { textDecorationLine: "underline" },
});
