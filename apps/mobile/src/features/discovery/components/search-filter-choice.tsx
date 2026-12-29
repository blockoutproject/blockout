import { useLocalSearchParams, useRouter } from "expo-router";
import { Layers } from "lucide-react-native";
import { useWatch } from "react-hook-form";
import { StyleSheet, View } from "react-native";
import type {
  SportingDivisionResponse,
  SportingSearchOptionsResponse,
} from "../../../../.generated/schemas/index.zod";
import {
  formatLabel,
  sportingGenderLabels,
} from "@/features/sporting/classification-presentation";
import { SportingLogo } from "@/features/sporting/match-consultation";
import { EntryRowSkeleton } from "@/shared/components/list-loading";
import { LoadingGroup } from "@/shared/components/loading-group";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { SelectionRow } from "@/shared/components/selection-row";
import { Sheet, SheetContent } from "@/shared/components/sheet";
import { ErrorState } from "@/shared/components/state-card";
import { tokens } from "@/shared/theme/tokens";
import { useSearchVisit } from "../forms/search-visit";
import type { SearchFilters } from "../model/search-filters";
import { searchFilterFields } from "./search-filters";

interface Choice {
  label: string;
  value: string;
  division?: SportingDivisionResponse;
}

function filterChoices(
  field: keyof SearchFilters,
  options: SportingSearchOptionsResponse,
): Choice[] {
  switch (field) {
    case "seasonId":
      return options.seasons.map(({ id, label }) => ({ value: id, label }));
    case "divisionId":
      return options.divisions.map((division) => ({
        value: division.id,
        label: division.name,
        division,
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

/** Selecting one value edits the retained draft. Back leaves all four values intact. */
export function SearchFilterChoice() {
  const { field } = useLocalSearchParams<{ field?: string }>();
  const router = useRouter();
  const visit = useSearchVisit();
  const { query, filters } = visit[visit.editing];
  const values = useWatch({ control: visit.draft.control });
  const criterion = searchFilterFields.find((entry) => entry.field === field);
  const options = filters ? query.data : undefined;
  const failed = hasReadError(query);
  const loadingContent = (
    <LoadingGroup label="Chargement des choix">
      {Array.from({ length: 3 }, (_, index) => (
        <EntryRowSkeleton key={index} trailing={false} />
      ))}
    </LoadingGroup>
  );

  function content() {
    if (!criterion) {
      return <ErrorState />;
    }
    if (failed || !options) {
      return !filters && !failed && query.isFetching ? (
        loadingContent
      ) : (
        <ReadFeedback query={query} loadingContent={loadingContent} />
      );
    }
    const { field, icon, all } = criterion;
    const select = (value?: string) => {
      visit.draft.setValue(field, value, { shouldDirty: true });
      router.back();
    };
    return (
      <View>
        <SelectionRow
          label={all}
          icon={field === "divisionId" ? Layers : icon}
          selected={values[field] === undefined}
          onPress={() => select()}
        />
        {filterChoices(field, options).map(({ label, value, division }) => (
          <SelectionRow
            key={value}
            label={label}
            selected={values[field] === value}
            icon={division ? undefined : icon}
            leading={
              division && (
                <View
                  style={[styles.division, { borderColor: division.color }]}
                >
                  <SportingLogo
                    kind="division"
                    identity={division}
                    size={tokens.size.media.row - 2 * tokens.border.subtle}
                    pendingPlaceholder="skeleton"
                  />
                </View>
              )
            }
            onPress={() => select(value)}
          />
        ))}
      </View>
    );
  }

  return (
    <Sheet
      title={criterion?.label ?? "Filtres"}
      back
      onClose={() => router.back()}
    >
      <SheetContent compact={!!criterion && !failed}>{content()}</SheetContent>
    </Sheet>
  );
}

const styles = StyleSheet.create({
  division: {
    borderRadius: tokens.radius.full,
    borderWidth: tokens.border.subtle,
  },
});
