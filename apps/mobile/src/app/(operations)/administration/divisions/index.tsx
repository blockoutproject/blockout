import { OperationalRoute } from "@/features/access/components/operational-route";
import { DivisionsScreen } from "@/features/sporting-administration/screens/divisions-screen";

export default function DivisionsRoute() {
  return (
    <OperationalRoute title="Divisions">
      <DivisionsScreen />
    </OperationalRoute>
  );
}
