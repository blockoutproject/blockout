import { Button } from "@/shared/components/button";
import { TextField, type TextFieldProps } from "@/shared/components/text-field";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  Controller,
  type Control,
  type FieldPathByValue,
} from "react-hook-form";
import { StyleSheet, Text, View, useWindowDimensions } from "react-native";
import type { AnnouncementValues } from "./announcement-values";

interface DraftTextProps extends Omit<
  TextFieldProps,
  "value" | "onChangeText" | "error"
> {
  control: Control<AnnouncementValues>;
  name: FieldPathByValue<AnnouncementValues, string>;
}

/** Applies the shared native text field and standard inline error to an editor field. */
export function DraftText({
  control,
  name,
  ...props
}: Readonly<DraftTextProps>) {
  return (
    <Controller
      control={control}
      name={name}
      render={({ field, fieldState }) => (
        <TextField
          {...props}
          ref={field.ref}
          value={field.value}
          onChangeText={field.onChange}
          onBlur={field.onBlur}
          error={fieldState.error?.message}
        />
      )}
    />
  );
}

/** The two editor modes share the selected action treatment used by other forms. */
export function DraftOptions<T extends string>({
  label,
  value,
  options,
  onChange,
  disabled,
}: Readonly<{
  label: string;
  value: T;
  options: readonly (readonly [T, string])[];
  onChange(value: T): void;
  disabled: boolean;
}>) {
  const { colors } = useTheme();
  const { fontScale } = useWindowDimensions();
  const stacked = fontScale > 1;
  return (
    <View style={styles.field}>
      <Text style={[tokens.typography.label, { color: colors.text }]}>
        {label}
      </Text>
      <View style={[styles.options, stacked && styles.stacked]}>
        {options.map(([key, text]) => (
          <View key={key} style={stacked ? undefined : styles.option}>
            <Button
              label={text}
              variant={key === value ? "primary" : "secondary"}
              selected={key === value}
              disabled={disabled}
              fullWidth
              onPress={() => onChange(key)}
            />
          </View>
        ))}
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  field: { gap: tokens.layout.form.labelGap },
  options: { flexDirection: "row", gap: tokens.layout.actions.gap },
  stacked: { flexDirection: "column" },
  option: { flex: 1, minWidth: 0 },
});
