import { useRouter } from "expo-router";
import { CalendarDays, Trophy, Users, Volleyball } from "lucide-react-native";
import { useEffect, useRef } from "react";
import { useWatch } from "react-hook-form";
import { StyleSheet, View } from "react-native";
import {
  formatLabel,
  genderLabel,
} from "@/features/sporting/classification-presentation";
import { ActionGroup } from "@/shared/components/action-group";
import { Button } from "@/shared/components/button";
import { ButtonSkeleton } from "@/shared/components/button-skeleton";
import { EntryRow } from "@/shared/components/entry-row";
import { EntryRowSkeleton } from "@/shared/components/list-loading";
import { LoadingGroup } from "@/shared/components/loading-group";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { Sheet, SheetContent } from "@/shared/components/sheet";
import { StatusBadge } from "@/shared/components/status-badge";
import { solidForeground } from "@/shared/theme/solid-foreground";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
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
  const { colors } = useTheme();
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
      const loadingContent = <SearchFiltersLoading />;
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
      <>
        <View>
          {searchFilterFields.map(({ field, label, icon, all }) => {
            const value = labels[field] ?? all;
            const fill = field === "divisionId" ? division?.color : undefined;
            const paint = fill
              ? { backgroundColor: fill, color: solidForeground(fill) }
              : { color: colors.text };
            return (
              <EntryRow
                key={field}
                choice
                icon={icon}
                label={label}
                accessibilityValue={{ text: value }}
                labelAccessory={
                  <StatusBadge
                    label={value}
                    tone="neutral"
                    outlined={false}
                    style={[styles.badge, paint]}
                  />
                }
                disclosure
                onPress={() =>
                  router.push({
                    pathname: "/search/choice",
                    params: { field },
                  })
                }
              />
            );
          })}
        </View>
        <ActionGroup adaptive="spread">
          <Button
            label="Réinitialiser"
            accessibilityLabel="Réinitialiser les filtres"
            fullWidth
            variant="secondary"
            onPress={() => reset(reconcileSearchFilters(undefined, options))}
          />
          <Button
            label="Appliquer"
            accessibilityLabel="Appliquer les filtres"
            fullWidth
            onPress={() =>
              void handleSubmit((draft) => {
                apply(reconcileSearchFilters(draft, options));
                router.back();
              })()
            }
          />
        </ActionGroup>
      </>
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

function SearchFiltersLoading() {
  return (
    <LoadingGroup label="Chargement des filtres" style={styles.loading}>
      <View>
        {searchFilterFields.map(({ field }) => (
          <EntryRowSkeleton key={field} />
        ))}
      </View>
      <ActionGroup adaptive="spread">
        <View style={styles.action}>
          <ButtonSkeleton />
        </View>
        <View style={styles.action}>
          <ButtonSkeleton />
        </View>
      </ActionGroup>
    </LoadingGroup>
  );
}

const styles = StyleSheet.create({
  badge: { borderWidth: 0, paddingHorizontal: tokens.spacing.tight },
  loading: { gap: tokens.layout.section.gap },
  action: { minWidth: tokens.layout.actions.minColumnWidth },
});
