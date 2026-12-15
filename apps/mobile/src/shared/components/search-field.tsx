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
import { FieldMessage } from "./field-message";

/** Native Search Field; the form owns text, validation and clearing, without truncating its draft. */
export interface SearchFieldProps extends TextInputProps {
  ref?: Ref<TextInputInstance>;
  label: string;
  error?: string;
  onClear: () => void;
}

/** Projects UI Library Input/Search through the approved search toolbar, including its conditional clear action. */
export function SearchField({
  label,
  error,
  onClear,
  value,
  editable = true,
  readOnly,
  onFocus,
  onBlur,
  style,
  ...input
}: Readonly<SearchFieldProps>) {
  const { colors } = useTheme();
  const [focused, setFocused] = useState(false);
  const isEditable = readOnly !== undefined ? !readOnly : editable;
  // The clear action owns its own disabled paint; sibling layers receive the same opacity exactly once.
  const opacity = isEditable ? 1 : tokens.opacity.disabled;
  return (
    <View style={styles.field}>
      <View style={styles.control}>
        <View
          pointerEvents="none"
          accessible={false}
          style={[
            StyleSheet.absoluteFill,
            styles.edge,
            {
              opacity,
              backgroundColor: colors.surface,
              borderColor: fieldBorderColor(colors, error, focused),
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
          {...input}
          value={value}
          editable={isEditable}
          accessibilityLabel={label}
          accessibilityHint={error}
          accessibilityState={{ disabled: !isEditable }}
          placeholderTextColor={colors.secondaryText}
          onFocus={(event) => {
            setFocused(true);
            onFocus?.(event);
          }}
          onBlur={(event) => {
            setFocused(false);
            onBlur?.(event);
          }}
          style={[styles.input, { color: colors.text, opacity }, style]}
        />
        {!!value && (
          <IconButton
            label="Effacer la recherche"
            targetSize={tokens.size.control.default}
            onPress={onClear}
            disabled={!isEditable}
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
      <FieldMessage error={error} disabled={!isEditable} />
    </View>
  );
}

const styles = StyleSheet.create({
  field: { gap: tokens.layout.form.labelGap },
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
    ...tokens.typography.body,
    flex: 1,
    minWidth: 0,
    paddingVertical: tokens.spacing.md,
  },
});
