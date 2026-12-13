import { useLocalSearchParams } from "expo-router";
import { z } from "zod";
import { OperationalRoute } from "@/features/access/components/operational-route";
import { PresentationScreen } from "@/features/sporting-administration/screens/presentation-screen";

const targetSchema = z.object({
  kind: z.enum(["club", "team", "pool", "division"]),
  id: z.string().uuid(),
});

/** Requires the actual F12 operational group and a valid original resource before mounting private queries. */
export default function PresentationRoute() {
  const params = targetSchema.safeParse(useLocalSearchParams());
  return (
    <OperationalRoute title="Administration technique">
      {params.success ? (
        <PresentationScreen
          key={`${params.data.kind}:${params.data.id}`}
          target={params.data}
        />
      ) : null}
    </OperationalRoute>
  );
}
