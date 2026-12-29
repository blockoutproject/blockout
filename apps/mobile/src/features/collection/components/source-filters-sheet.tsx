import { usePreventRemove } from "expo-router";
import { ListChecks, MapPin } from "lucide-react-native";
import { useState } from "react";
import {
  SourceCatalogStatusEnum,
  type CollectionProviderEnum,
} from "../../../../.generated/schemas/index.zod";
import {
  FilterField,
  FilterSheetForm,
} from "@/shared/components/filter-sheet-form";
import { SelectionList } from "@/shared/components/selection-list";
import { Sheet, SheetContent } from "@/shared/components/sheet";
import { supportsSourceScopeFilter } from "../model/collection-operator-source";
import {
  sourceCatalogLabels,
  sourceScopeLabels,
  sourceScopes,
  type SourceFilters,
} from "../model/source-catalogue";

// Keep observed statuses ahead of sources that have yet to be read.
const statuses: SourceCatalogStatusEnum[] = [
  ...SourceCatalogStatusEnum.options.filter((status) => status !== "not-read"),
  "not-read",
];

const fields = {
  status: {
    label: "Statut",
    icon: ListChecks,
    all: "Tous les statuts",
    options: statuses.map((value) => ({
      value,
      label: sourceCatalogLabels[value],
    })),
  },
  scope: {
    label: "Périmètre",
    icon: MapPin,
    all: "Tous les périmètres",
    options: sourceScopes,
  },
};

export function SourceFiltersSheet({
  provider,
  initial,
  onApply,
  onClose,
}: Readonly<{
  provider: CollectionProviderEnum;
  initial: SourceFilters;
  onApply: (draft: SourceFilters) => void;
  onClose: () => void;
}>) {
  const [draft, setDraft] = useState(initial);
  const [choice, setChoice] = useState<keyof SourceFilters>();
  const closeChoice = () => setChoice(undefined);
  usePreventRemove(choice !== undefined, closeChoice);
  const field = choice && fields[choice];

  return (
    <Sheet
      title={field?.label ?? "Filtres"}
      back={!!choice}
      onClose={choice ? closeChoice : onClose}
    >
      <SheetContent compact>
        {choice && field ? (
          <SelectionList
            variant="open"
            icon={field.icon}
            options={[{ value: undefined, label: field.all }, ...field.options]}
            selected={draft[choice]}
            onSelect={(value) => {
              setDraft({ ...draft, [choice]: value });
              closeChoice();
            }}
          />
        ) : (
          <FilterSheetForm
            onApply={() => onApply(draft)}
            onReset={() => setDraft({})}
          >
            <FilterField
              label={fields.status.label}
              icon={fields.status.icon}
              value={
                draft.status
                  ? sourceCatalogLabels[draft.status]
                  : fields.status.all
              }
              onPress={() => setChoice("status")}
            />
            {supportsSourceScopeFilter(provider) && (
              <FilterField
                label={fields.scope.label}
                icon={fields.scope.icon}
                value={
                  draft.scope
                    ? sourceScopeLabels[draft.scope]
                    : fields.scope.all
                }
                onPress={() => setChoice("scope")}
              />
            )}
          </FilterSheetForm>
        )}
      </SheetContent>
    </Sheet>
  );
}
