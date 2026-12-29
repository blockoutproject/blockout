import { fieldBorderColor } from "./control-styles";
import { Search, X } from "lucide-react-native";
import { useState, type Ref } from "react";
import {
  StyleSheet,
  TextInput,
  View,
  type TextInputInstance,
  type TextInputProps,
} from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { IconButton } from "./icon-button";

/** Native Search Field; the form owns text, validation and clearing, without truncating its draft. */
export interface SearchFieldProps extends TextInputProps {
  ref?: Ref<TextInputInstance>;
  label: string;
  matte?: boolean;
  error?: string;
  onClear: () => void;
}

/** Native readOnly takes precedence over editable for both the control and its message. */
export function isSearchDisabled({
  readOnly,
  editable,
}: Pick<SearchFieldProps, "readOnly" | "editable">) {
  return readOnly ?? editable === false;
}

/** Projects UI Library Input/Search through the approved search toolbar, including its conditional clear action. */
export function SearchField({
  label,
  matte = false,
  error,
  onClear,
  value,
  editable,
  readOnly,
  onFocus,
  onBlur,
  style,
  ...input
}: Readonly<SearchFieldProps>) {
  const { colors } = useTheme();
  const [focused, setFocused] = useState(false);
  const disabled = isSearchDisabled({ readOnly, editable });
  // The clear action owns its own disabled paint; sibling layers receive the same opacity exactly once.
  const opacity = disabled ? tokens.opacity.disabled : 1;
  return (
    <View style={[styles.control, matte && styles.matte]}>
      <View
        pointerEvents="none"
        accessible={false}
        style={[
          StyleSheet.absoluteFill,
          styles.edge,
          matte && styles.matte,
          {
            opacity,
            backgroundColor: matte ? colors.subtle : colors.surface,
            borderColor:
              matte && !focused && !error
                ? "transparent"
                : fieldBorderColor(colors, error, focused),
          },
        ]}
      />
      <Search
        accessible={false}
        color={colors.icon}
        size={tokens.size.icon.md}
        opacity={opacity}
        nonScalingStroke
      />
      <TextInput
        placeholder={label}
        autoCorrect={false}
        returnKeyType="search"
        {...input}
        value={value}
        editable={!disabled}
        accessibilityLabel={label}
        accessibilityHint={error}
        accessibilityState={{ disabled }}
        placeholderTextColor={colors.secondaryText}
        onFocus={(event) => {
          setFocused(true);
          onFocus?.(event);
        }}
        onBlur={(event) => {
          setFocused(false);
          onBlur?.(event);
        }}
        style={[
          styles.input,
          matte ? tokens.typography.input : tokens.typography.body,
          { color: colors.text, opacity },
          style,
        ]}
      />
      {!!value && (
        <IconButton
          label="Effacer la recherche"
          targetSize={tokens.size.control.default}
          onPress={onClear}
          disabled={disabled}
        >
          <X
            accessible={false}
            color={colors.icon}
            size={tokens.size.icon.md}
            nonScalingStroke
          />
        </IconButton>
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  matte: { borderRadius: tokens.radius.full },
  control: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    minHeight: tokens.size.control.default,
    borderRadius: tokens.radius.control,
    paddingLeft: tokens.spacing.md,
    paddingRight: tokens.spacing.xs,
    overflow: "hidden",
  },
  // The inside stroke keeps the field at 48 points when its 48-point clear target appears.
  edge: {
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.control,
  },
  input: {
    flex: 1,
    minWidth: 0,
    paddingVertical: tokens.spacing.md,
  },
});
