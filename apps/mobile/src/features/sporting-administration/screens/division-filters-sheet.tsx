import { useLocalSearchParams, useRouter } from "expo-router";
import { ListChecks } from "lucide-react-native";
import { SelectionList } from "@/shared/components/selection-list";
import { Sheet, SheetContent } from "@/shared/components/sheet";
import { divisionStatusFromParam } from "../model/division-status";

const statuses = [
  { value: "active", label: "Actives" },
  { value: "inactive", label: "Inactives" },
] as const;

export function DivisionFiltersSheet() {
  const router = useRouter();
  const { status } = useLocalSearchParams<{ status?: string }>();

  return (
    <Sheet title="Statut des divisions" onClose={() => router.back()}>
      <SheetContent compact>
        <SelectionList
          variant="open"
          icon={ListChecks}
          options={statuses}
          selected={divisionStatusFromParam(status)}
          onSelect={(status) =>
            router.dismissTo({
              pathname: "/administration/divisions",
              params: { status },
            })
          }
        />
      </SheetContent>
    </Sheet>
  );
}
