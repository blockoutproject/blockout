import { useRouter } from "expo-router";
import { CalendarDays, Trophy, Users, Volleyball } from "lucide-react-native";
import { useEffect, useRef } from "react";
import { useWatch } from "react-hook-form";
import {
  formatLabel,
  genderLabel,
} from "@/features/sporting/classification-presentation";
import {
  FilterField,
  FilterSheetForm,
  FilterSheetLoading,
} from "@/shared/components/filter-sheet-form";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { Sheet, SheetContent } from "@/shared/components/sheet";
import { useSearchVisit } from "../forms/search-visit";
import { reconcileSearchFilters } from "../model/search-filters";

export const searchFilterFields = [
  {
    field: "seasonId",
    label: "Saison",
    icon: CalendarDays,
    all: "Toutes les saisons",
  },
  {
    field: "divisionId",
    label: "Division",
    icon: Trophy,
    all: "Tout afficher",
  },
  { field: "format", label: "Format", icon: Volleyball, all: "Tout afficher" },
  { field: "gender", label: "Genre", icon: Users, all: "Tout afficher" },
] as const;

/** The panel owns its initial draft. A selector or a covered visit must not initialize it again. */
export function SearchFilters() {
  const router = useRouter();
  const visit = useSearchVisit();
  const { query, apply, filters } = visit[visit.editing];
  const { reset, getValues, handleSubmit, control } = visit.draft;
  const initialized = useRef(false);
  const values = useWatch({ control });
  const options = query.data;
  const failed = hasReadError(query);
  useEffect(() => {
    if (!query.isSuccess || !options || !filters) {
      return;
    }
    if (!initialized.current) {
      initialized.current = true;
      reset(filters);
      return;
    }
    const current = getValues();
    const next = reconcileSearchFilters(current, options);
    if (next !== current) {
      reset(next, { keepDirty: true });
    }
  }, [query.isSuccess, options, filters, getValues, reset]);

  function content() {
    if (failed || !options || !filters) {
      const loadingContent = (
        <FilterSheetLoading count={searchFilterFields.length} />
      );
      return !filters && !failed && query.isFetching ? (
        loadingContent
      ) : (
        <ReadFeedback query={query} loadingContent={loadingContent} />
      );
    }

    const division = options.divisions.find(
      ({ id }) => id === values.divisionId,
    );
    const labels = {
      seasonId: options.seasons.find(({ id }) => id === values.seasonId)?.label,
      divisionId: division?.name,
      format: formatLabel(values.format),
      gender: genderLabel(values.gender),
    };

    return (
      <FilterSheetForm
        onReset={() => reset(reconcileSearchFilters(undefined, options))}
        onApply={() =>
          void handleSubmit((draft) => {
            apply(reconcileSearchFilters(draft, options));
            router.back();
          })()
        }
      >
        {searchFilterFields.map(({ field, label, icon, all }) => (
          <FilterField
            key={field}
            icon={icon}
            label={label}
            value={labels[field] ?? all}
            fill={field === "divisionId" ? division?.color : undefined}
            onPress={() =>
              router.push({ pathname: "/search/choice", params: { field } })
            }
          />
        ))}
      </FilterSheetForm>
    );
  }

  return (
    <Sheet
      title={`Filtrer les ${visit.editing === "team" ? "équipes" : "poules"}`}
      onClose={() => router.back()}
    >
      <SheetContent compact={!failed}>{content()}</SheetContent>
    </Sheet>
  );
}
