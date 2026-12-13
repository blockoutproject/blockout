import { useState, type PropsWithChildren } from "react";
import { Modal, Text } from "react-native";
import { SafeAreaProvider } from "react-native-safe-area-context";
import { useAccountSession } from "@/features/accounts/current-account";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { Surface } from "@/shared/components/surface";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { GateView, type GateViewProps } from "./gate-view";

type Preview =
  | { gate: "maintenance"; maintenance: GateViewProps["maintenance"] }
  | { gate: "update"; updateMessage: string | null; storeUrl: string | null };

interface SettingsContentProps {
  dirty: boolean;
  busy: boolean;
  canSave: boolean;
  saving: boolean;
  onPreview(open: (content: Preview) => void): void;
  onSave(): void;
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
  const { colors, reducedMotion } = useTheme();
  const session = useAccountSession();
  const [preview, setPreview] = useState<Preview>();
  // A blocked read hides the form. Recovery restores the draft without reopening a stale preview.
  if (busy && preview) {
    setPreview(undefined);
  }

  function closePreview() {
    setPreview(undefined);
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
          onPress={() => onPreview(setPreview)}
          disabled={busy}
        />
        <Button
          fullWidth
          label="Enregistrer"
          onPress={onSave}
          disabled={!canSave}
          loading={saving}
        />
      </ActionGroup>
      <Modal
        visible={!!preview}
        animationType={reducedMotion ? "none" : "slide"}
        onRequestClose={closePreview}
      >
        {preview && (
          <SafeAreaProvider>
            {/* iOS can retain a closing modal. Retire its store callbacks with the preview. */}
            <ActionFeedbackProvider scopeKey={session.subject ?? "guest"}>
              <GateView {...preview} onClose={closePreview} />
            </ActionFeedbackProvider>
          </SafeAreaProvider>
        )}
      </Modal>
    </Surface>
  );
}
