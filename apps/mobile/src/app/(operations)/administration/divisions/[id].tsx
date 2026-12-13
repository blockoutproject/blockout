import { useLocalSearchParams } from "expo-router";
import { z } from "zod";
import { OperationalRoute } from "@/features/access/components/operational-route";
import { PresentationScreen } from "@/features/sporting-administration/screens/presentation-screen";

/** The division editor admits presentation and lifecycle operators, keeping their commands independent. */
export default function DivisionRoute() {
  const params = z
    .object({ id: z.string().uuid() })
    .safeParse(useLocalSearchParams());
  return (
    <OperationalRoute title="Personnaliser la division">
      {params.success ? (
        <PresentationScreen
          key={params.data.id}
          target={{ kind: "division", id: params.data.id }}
        />
      ) : null}
    </OperationalRoute>
  );
}
