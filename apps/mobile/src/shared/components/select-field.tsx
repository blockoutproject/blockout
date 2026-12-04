import { ChevronDown } from "lucide-react-native";
import { Pressable, StyleSheet, Text, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { useTheme } from "@/shared/theme/theme-provider";
import { FieldMessage } from "./field-message";
import { fieldBorderColor } from "./control-styles";

/** Controlled selection trigger; the caller owns options, navigation and the accepted value. */
export interface SelectFieldProps {
  label: string;
  value?: string;
  disabled?: boolean;
  helper?: string;
  error?: string;
  onPress: () => void;
}

/** Uses the same validation feedback as text and image controls. */
export function SelectField({
  label,
  value,
  disabled = false,
  helper,
  error,
  onPress,
}: Readonly<SelectFieldProps>) {
  const { colors } = useTheme();
  return (
    <View
      // Keep the native parent stable when disabled opacity changes during route removal.
      collapsable={false}
      style={[styles.field, disabled && styles.disabled]}
    >
      <Text style={[tokens.typography.label, { color: colors.text }]}>
        {label}
      </Text>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={label}
        accessibilityValue={{ text: value ?? "Choisir…" }}
        accessibilityHint={error ?? helper}
        accessibilityState={{ disabled }}
        disabled={disabled}
        onPress={onPress}
        style={({ pressed }) => [
          styles.control,
          {
            backgroundColor: colors.raised,
            borderColor: fieldBorderColor(colors, error),
            opacity: pressed ? tokens.opacity.pressed : 1,
          },
        ]}
      >
        <Text
          numberOfLines={2}
          style={[
            styles.value,
            { color: value ? colors.text : colors.secondaryText },
          ]}
        >
          {value ?? "Choisir…"}
        </Text>
        <ChevronDown
          accessible={false}
          size={tokens.size.icon.sm}
          color={colors.icon}
        />
      </Pressable>
      <FieldMessage error={error} helper={helper} />
    </View>
  );
}

const styles = StyleSheet.create({
  field: { flex: 1, minWidth: 0, gap: tokens.layout.form.labelGap },
  control: {
    minHeight: tokens.size.control.default,
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
    padding: tokens.spacing.md,
    borderWidth: tokens.border.thin,
    borderRadius: tokens.radius.control,
  },
  value: { ...tokens.typography.strong, flex: 1 },
  disabled: { opacity: tokens.opacity.disabled },
});
