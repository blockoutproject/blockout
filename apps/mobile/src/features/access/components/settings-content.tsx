import type { PropsWithChildren } from "react";
import { Text } from "react-native";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { Surface } from "@/shared/components/surface";
import { useFormSubmission } from "@/shared/forms/use-form-submission";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

interface SettingsContentProps {
  dirty: boolean;
  busy: boolean;
  canSave: boolean;
  saving: boolean;
  onPreview(): void;
  onSave(): Promise<void>;
}

/** Both editors keep their fields and validation while sharing the content hierarchy and actions. */
export function SettingsContent({
  children,
  dirty,
  busy,
  canSave,
  saving,
  onPreview,
  onSave,
}: Readonly<PropsWithChildren<SettingsContentProps>>) {
  const { colors } = useTheme();
  const submission = useFormSubmission();

  async function save() {
    try {
      await submission.run(onSave);
    } catch {
      // Only the mounted mutation observer reports the failure.
    }
  }

  return (
    <Surface style={{ gap: tokens.layout.form.gap }}>
      <Text
        accessibilityRole="header"
        style={[tokens.typography.heading, { color: colors.text }]}
      >
        Contenu affiché
      </Text>
      {children}
      {dirty && (
        <Text
          style={[tokens.typography.metadata, { color: colors.secondaryText }]}
        >
          Modifications non enregistrées
        </Text>
      )}
      <ActionGroup adaptive>
        <Button
          fullWidth
          variant="secondary"
          label="Aperçu"
          onPress={onPreview}
          disabled={busy}
        />
        <Button
          fullWidth
          label="Enregistrer"
          onPress={() => void save()}
          disabled={!canSave}
          loading={saving}
        />
      </ActionGroup>
    </Surface>
  );
}
