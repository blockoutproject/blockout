import { Stack } from "expo-router";
import { OperationalRoute } from "@/features/access/components/operational-route";
import { useSheetScreenOptions } from "@/shared/components/sheet";
import { useStackScreenOptions } from "@/shared/native/stack-screen-options";

/** Collection operations retain F12's current minimum-version/identity admission independently of ordinary access. */
export default function CollectionLayout() {
  const screenOptions = useStackScreenOptions();
  const sheetOptions = useSheetScreenOptions();
  return (
    <OperationalRoute title="Collectes">
      <Stack screenOptions={screenOptions}>
        <Stack.Screen name="[seasonId]/actions" options={sheetOptions} />
        <Stack.Screen
          name="clubs/[family]/bilan-filters"
          options={sheetOptions}
        />
        <Stack.Screen
          name="[seasonId]/controls/[provider]/bilan-filters"
          options={sheetOptions}
        />
        <Stack.Screen
          name="[seasonId]/controls/[provider]/sources-filters"
          options={sheetOptions}
        />
      </Stack>
    </OperationalRoute>
  );
}
