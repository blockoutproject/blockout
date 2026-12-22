import { useNavigation, useRouter } from "expo-router";
import {
  useContext,
  useId,
  useLayoutEffect,
  useRef,
  type PropsWithChildren,
} from "react";
import { Text } from "react-native";
import { SettingsPreviewContext, type Preview } from "./settings-preview";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { Surface } from "@/shared/components/surface";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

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
  const { colors } = useTheme();
  const { setPreview } = useContext(SettingsPreviewContext) ?? {};
  const router = useRouter();
  const navigation = useNavigation();
  const owner = useId();
  const available = useRef(false);

  // The form retains its draft on read failure, but the preview and pending validation expire.
  useLayoutEffect(() => {
    available.current = !busy;
    return () => {
      available.current = false;
      setPreview?.((current) =>
        current?.owner === owner ? undefined : current,
      );
    };
  }, [busy, owner, setPreview]);

  function openPreview(content: Preview) {
    if (setPreview && available.current && navigation.isFocused()) {
      setPreview({ ...content, owner });
      router.push("/administration/settings-preview");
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
          onPress={() => onPreview(openPreview)}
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
    </Surface>
  );
}
