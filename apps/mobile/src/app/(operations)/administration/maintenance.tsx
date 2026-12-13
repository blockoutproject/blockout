import { OperationalRoute } from "@/features/access/components/operational-route";
import { MaintenanceSettingsScreen } from "@/features/access/screens/maintenance-settings-screen";

export default function MaintenanceRoute() {
  return (
    <OperationalRoute title="Maintenance">
      <MaintenanceSettingsScreen />
    </OperationalRoute>
  );
}
