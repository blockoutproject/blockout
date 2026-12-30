import { fieldBorderColor } from "./control-styles";
import { useState, type Ref } from "react";
import {
  Platform,
  StyleSheet,
  Text,
  TextInput,
  View,
  type TextInputProps,
  type TextInputInstance,
} from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { FieldMessage } from "./field-message";

/** A native input contract; features retain values, validation, submission and secure-entry decisions. */
export interface TextFieldProps extends TextInputProps {
  /** Forwards form-owned native focus to this input after validation errors. */
  ref?: Ref<TextInputInstance>;
  label: string;
  helper?: string;
  error?: string;
}

/** Preserves the label and current draft while presenting helper/error and native focus semantics. */
export function TextField({
  label,
  helper,
  error,
  editable = true,
  readOnly,
  multiline = false,
  onFocus,
  onBlur,
  style,
  ...input
}: Readonly<TextFieldProps>) {
  const { colors } = useTheme();
  const [focused, setFocused] = useState(false);
  const url = input.keyboardType === "url" && !multiline;
  const isEditable = readOnly !== undefined ? !readOnly : editable;
  return (
    <View
      // Keep label and input parentage stable when the disabled opacity ends during a native save transition.
      collapsable={false}
      style={[styles.field, !isEditable && styles.disabled]}
    >
      <Text style={[styles.label, { color: colors.text }]}>{label}</Text>
      <TextInput
        // Keep the host visible at rest and let the native editor own the focused cursor.
        lineBreakModeIOS={url ? "tail" : undefined}
        selection={
          url && !focused && Platform.OS === "android"
            ? { start: 0 }
            : undefined
        }
        {...input}
        accessibilityLabel={label}
        accessibilityHint={error ?? helper}
        accessibilityState={{ disabled: !isEditable }}
        editable={isEditable}
        multiline={multiline}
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
          multiline && styles.multiline,
          {
            color: colors.text,
            backgroundColor: colors.raised,
            borderColor: fieldBorderColor(colors, error, focused),
          },
          style,
        ]}
      />
      <FieldMessage error={error} helper={helper} />
    </View>
  );
}

const styles = StyleSheet.create({
  field: { gap: tokens.layout.form.labelGap },
  disabled: { opacity: tokens.opacity.disabled },
  label: tokens.typography.label,
  input: {
    ...tokens.typography.body,
    minHeight: tokens.size.control.default,
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.control,
    padding: tokens.spacing.md,
  },
  multiline: { minHeight: 96, textAlignVertical: "top" },
});
