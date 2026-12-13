import type { PropsWithChildren } from "react";
import { StyleSheet, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { ActionGroup } from "./action-group";
import { Button } from "./button";
import { ButtonPairSkeleton } from "./button-skeleton";

/** The filter form keeps the same control spacing and actions while each feature owns its draft. */
export function FilterSheetForm({
  children,
  onApply,
  onReset,
}: Readonly<PropsWithChildren<{ onApply: () => void; onReset: () => void }>>) {
  return (
    <View style={styles.form}>
      {children}
      <ActionGroup>
        <Button label="Appliquer les filtres" fullWidth onPress={onApply} />
        <Button
          label="Réinitialiser les filtres"
          fullWidth
          variant="secondary"
          onPress={onReset}
        />
      </ActionGroup>
    </View>
  );
}

export function FilterSheetActionsSkeleton() {
  return <ButtonPairSkeleton />;
}

const styles = StyleSheet.create({
  form: { gap: tokens.layout.form.gap },
});
