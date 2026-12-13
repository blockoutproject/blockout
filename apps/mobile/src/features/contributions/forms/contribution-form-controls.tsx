import { Controller, type Control } from "react-hook-form";
import { TextAction } from "@/shared/components/text-action";
import { TextField } from "@/shared/components/text-field";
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
  return (
    <TextAction
      label="Retirer"
      tone="destructive"
      typography="body"
      disabled={disabled}
      loading={loading}
      onPress={onPress}
      size="compact"
    />
  );
}
