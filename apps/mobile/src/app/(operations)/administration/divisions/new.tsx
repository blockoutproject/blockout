import { OperationalRoute } from "@/features/access/components/operational-route";
import { CreateDivisionScreen } from "@/features/sporting-administration/screens/create-division-screen";

export default function CreateDivisionRoute() {
  return (
    <OperationalRoute title="Créer une division">
      <CreateDivisionScreen />
    </OperationalRoute>
  );
}
