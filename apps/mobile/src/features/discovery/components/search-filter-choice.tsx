import { useLocalSearchParams, useRouter } from "expo-router";
import { Layers } from "lucide-react-native";
import type { ReactNode } from "react";
import { useWatch } from "react-hook-form";
import { View } from "react-native";
import type { SportingSearchOptionsResponse } from "../../../../.generated/schemas/index.zod";
import { Sheet } from "@/shared/components/sheet";
import { ListLoading } from "@/shared/components/list-loading";
import { ErrorState } from "@/shared/components/state-card";
import { ReadFeedback } from "@/shared/components/read-feedback";
import { SelectionRow } from "@/shared/components/selection-row";
import {
  formatLabel,
  sportingGenderLabels,
} from "@/features/sporting/classification-presentation";
import { useSearchVisit } from "../forms/search-visit";
import type { SearchFilters } from "../model/search-filters";
import { filterCriteria, SearchFilterIcon } from "./search-filter-icon";

function choices(
  field: keyof SearchFilters,
  options: SportingSearchOptionsResponse,
): { value: string; label: string; icon?: ReactNode }[] {
  switch (field) {
    case "seasonId":
      return options.seasons.map(({ id, label }) => ({ value: id, label }));
    case "divisionId":
      return options.divisions.map((division) => ({
        value: division.id,
        label: division.name,
        icon: <SearchFilterIcon division={division} />,
      }));
    case "format":
      return options.formats.map((value) => ({
        value,
        label: formatLabel(value),
      }));
    case "gender":
      return options.genders.map((value) => ({
        value,
        label: sportingGenderLabels[value],
      }));
  }
}

/** A selection edits one draft value. Only Filters can apply the draft. */
export function SearchFilterChoice() {
  const { field } = useLocalSearchParams<{ field?: string }>();
  const router = useRouter();
  const visit = useSearchVisit();
  const { query, options, initializing } = visit[visit.editing];
  const values = useWatch({ control: visit.draft.control });
  if (
    field !== "seasonId" &&
    field !== "divisionId" &&
    field !== "format" &&
    field !== "gender"
  ) {
    return (
      <Sheet search="choice" title="Filtres" onClose={() => router.back()}>
        <ErrorState />
      </Sheet>
    );
  }
  const { title, icon, unrestricted } = filterCriteria[field];
  const loadingContent = (
    <ListLoading label="Chargement des choix" variant="choice" />
  );
  const select = (value: SearchFilters[typeof field]) => {
    visit.draft.setValue(field, value);
    router.back();
  };
  return (
    <Sheet search="choice" title={title} onClose={() => router.back()}>
      {!options ? (
        initializing ? (
          loadingContent
        ) : (
          <ReadFeedback query={query} loadingContent={loadingContent} />
        )
      ) : (
        <View>
          <SelectionRow
            label={unrestricted}
            icon={
              <SearchFilterIcon icon={field === "divisionId" ? Layers : icon} />
            }
            selected={values[field] === undefined}
            onPress={() => select(undefined)}
          />
          {choices(field, options).map((choice) => (
            <SelectionRow
              key={choice.value}
              label={choice.label}
              icon={choice.icon ?? <SearchFilterIcon icon={icon} />}
              selected={values[field] === choice.value}
              onPress={() => select(choice.value)}
            />
          ))}
        </View>
      )}
    </Sheet>
  );
}
