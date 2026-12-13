import { OperationalRoute } from "@/features/access/components/operational-route";
import { ApplicationVersionsSettingsScreen } from "@/features/access/screens/application-versions-settings-screen";

export default function ApplicationVersionsRoute() {
  return (
    <OperationalRoute title="Versions minimales">
      <ApplicationVersionsSettingsScreen />
    </OperationalRoute>
  );
}
