import { useMaintenanceSettings } from "../api/use-maintenance-settings";
import { AdministrationSettingsPage } from "../components/administration-settings-page";
import { MaintenanceLoading } from "../components/settings-loading";
import { MaintenanceForm } from "../forms/maintenance-form";

export function MaintenanceSettingsScreen() {
  const editing = useMaintenanceSettings();

  return (
    <AdministrationSettingsPage
      title="Maintenance"
      account={editing.account}
      canManage={editing.canManage}
      query={editing.query}
      saving={editing.content.isPending || editing.activation.isPending}
      loadingContent={<MaintenanceLoading />}
      renderForm={(settings, disabled, preview) => (
        <MaintenanceForm
          settings={settings}
          editing={editing}
          disabled={disabled}
          preview={preview}
        />
      )}
    />
  );
}
