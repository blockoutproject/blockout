import { useApplicationVersionsSettings } from "../api/use-application-versions-settings";
import { AdministrationSettingsPage } from "../components/administration-settings-page";
import { ApplicationVersionsLoading } from "../components/settings-loading";
import { ApplicationVersionsForm } from "../forms/application-versions-form";

export function ApplicationVersionsSettingsScreen() {
  const editing = useApplicationVersionsSettings();

  return (
    <AdministrationSettingsPage
      title="Versions minimales"
      account={editing.account}
      canManage={editing.canManage}
      query={editing.query}
      saving={editing.content.isPending}
      loadingContent={<ApplicationVersionsLoading />}
      renderForm={(settings, disabled, preview) => (
        <ApplicationVersionsForm
          settings={settings}
          editing={editing}
          disabled={disabled}
          preview={preview}
        />
      )}
    />
  );
}
