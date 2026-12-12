import { StyleSheet } from "react-native";
import { useAdministrationCapabilities } from "@/features/access/api/use-administration-capabilities";
import { AdministrationSettingsPage } from "@/features/access/components/administration-settings-page";
import { ButtonSkeleton } from "@/shared/components/button-skeleton";
import { FieldSkeleton } from "@/shared/components/form-loading";
import { LoadingGroup } from "@/shared/components/loading-group";
import { Surface } from "@/shared/components/surface";
import { TextSkeleton } from "@/shared/components/text-skeleton";
import { tokens } from "@/shared/theme/tokens";
import { useAnnouncementSettings } from "../api/use-announcement-settings";
import { AnnouncementForm } from "../forms/announcement-form";

/** Hosts the editor under the same retained form and read-feedback owner as the other settings. */
export function AnnouncementSettingsScreen() {
  const { permissions, account } = useAdministrationCapabilities();
  const canManage = permissions?.manageAnnouncements === true;
  const editing = useAnnouncementSettings(canManage);

  return (
    <AdministrationSettingsPage
      title="Annonces"
      account={account}
      canManage={canManage}
      query={editing.query}
      saving={editing.publish.isPending || editing.withdraw.isPending}
      loadingContent={
        <LoadingGroup label="Chargement des annonces" style={styles.form}>
          <FieldSkeleton labelWidth={56} />
          <Surface>
            <TextSkeleton width="48%" />
          </Surface>
          <Surface style={styles.form}>
            <FieldSkeleton />
            <ButtonSkeleton />
          </Surface>
        </LoadingGroup>
      }
      renderForm={(settings, disabled) => (
        <AnnouncementForm
          settings={settings}
          editing={editing}
          disabled={disabled}
        />
      )}
    />
  );
}

const styles = StyleSheet.create({
  form: { gap: tokens.layout.form.gap },
});
