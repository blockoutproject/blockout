import { Controller, type Control } from "react-hook-form";
import { Pressable, StyleSheet, Text } from "react-native";
import {
  controlOpacity,
  subtleActionSurface,
} from "@/shared/components/control-styles";
import { LoadingIndicator } from "@/shared/components/loading-indicator";
import { TextField } from "@/shared/components/text-field";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import type { ContributionValues } from "../schemas/contribution-schema";

export function ContributionUrlField({
  control,
  editable,
}: Readonly<{ control: Control<ContributionValues>; editable: boolean }>) {
  return (
    <Controller
      control={control}
      name="url"
      render={({ field, fieldState }) => (
        <TextField
          ref={field.ref}
          label="Adresse du lien"
          value={field.value}
          onChangeText={field.onChange}
          onBlur={field.onBlur}
          autoCapitalize="none"
          autoCorrect={false}
          keyboardType="url"
          editable={editable}
          error={fieldState.error?.message}
          helper="YouTube, Twitch ou Facebook"
        />
      )}
    />
  );
}

export function ContributionWithdrawalButton({
  disabled,
  loading,
  onPress,
}: Readonly<{ disabled: boolean; loading: boolean; onPress: () => void }>) {
  const { colors } = useTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel="Retirer"
      accessibilityState={{ disabled: disabled || loading, busy: loading }}
      disabled={disabled || loading}
      onPress={onPress}
      style={({ pressed }) => [
        styles.withdraw,
        subtleActionSurface(colors),
        { opacity: controlOpacity(disabled, pressed) },
      ]}
    >
      <Text
        style={[
          tokens.typography.body,
          {
            color: colors.error,
            opacity: loading ? 0 : 1,
            textDecorationLine: "underline",
          },
        ]}
      >
        Retirer
      </Text>
      {loading && (
        <LoadingIndicator
          color={colors.error}
          style={StyleSheet.absoluteFill}
        />
      )}
    </Pressable>
  );
}

const styles = StyleSheet.create({
  withdraw: {
    minHeight: tokens.touch.minimum,
    minWidth: tokens.touch.minimum,
    borderRadius: tokens.radius.full,
    justifyContent: "center",
    alignItems: "center",
  },
});
