import { zodResolver } from "@hookform/resolvers/zod";
import { hashKey } from "@tanstack/react-query";
import { useIsFocused, useRouter } from "expo-router";
import { Eraser, Search } from "lucide-react-native";
import { useEffect, useState } from "react";
import { useController, useForm } from "react-hook-form";
import { View } from "react-native";
import { Button } from "@/shared/components/button";
import { Page } from "@/shared/components/page";
import { PagedTabs } from "@/shared/components/paged-tabs";
import {
  SearchToolbar,
  searchToolbarMinHeight,
} from "@/shared/components/search-toolbar";
import { searchLengthError } from "@/shared/forms/use-submitted-search";
import { tokens } from "@/shared/theme/tokens";
import {
  createDiscoveryContext,
  type DiscoveryResource,
} from "../api/discovery-context";
import { SearchResultsPreview } from "../components/search-results";
import { SearchScene, useSearchTab } from "../components/search-scene";
import { searchValues } from "../forms/search-values";
import { useSearchVisit } from "../forms/search-visit";
import { reconcileSearchFilters } from "../model/search-filters";
import { searchSchema, type SearchValues } from "../schemas/search-schema";

const searchTabs = [
  { id: "team", label: "Équipes" },
  { id: "pool", label: "Poules" },
  { id: "club", label: "Clubs" },
] as const;

/** One search visit keeps its shared text and both sporting selections across routes. */
export function SearchScreen() {
  const visit = useSearchVisit();
  const { resetVisit } = visit;
  // The shared modal provider outlives this route; only a genuine unmount ends its visit, not a tab switch or sheet.
  useEffect(() => resetVisit, [resetVisit]);
  const router = useRouter();
  const [resource, setResource] = useState<DiscoveryResource>("team");
  const focused = useIsFocused();
  const { control, reset, setFocus } = useForm<SearchValues>({
    defaultValues: searchValues(),
    resolver: zodResolver(searchSchema),
    mode: "onChange",
  });
  const { field, fieldState } = useController({ control, name: "q" });
  const text = field.value;
  const examples = !/[^\p{White_Space}]/u.test(text);
  const searchable = !examples && searchSchema.safeParse({ q: text }).success;
  const context = {
    selected: resource,
    focused,
    examples,
    queryText: searchable ? text : "",
  };
  const tabs = {
    team: useSearchTab("team", context),
    pool: useSearchTab("pool", context),
    club: useSearchTab("club", context),
  };
  const textKey = searchable
    ? hashKey(createDiscoveryContext("club", { q: text }).queryKey)
    : undefined;

  function hasChangedFilters(target: DiscoveryResource) {
    if (target === "club") {
      return false;
    }
    const { filters: applied, query } = visit[target];
    return (
      !!applied &&
      (applied.seasonId !== query.data?.seasons[0]?.id ||
        !!applied.divisionId ||
        !!applied.format ||
        !!applied.gender)
    );
  }

  /** Clearing resets the editable query and validation without altering the selected resource tab. */
  function clearSearch() {
    reset(searchValues());
  }

  /** The empty-state action resets the shared text and this resource's sporting filters. */
  function clearCriteria(target: DiscoveryResource) {
    clearSearch();
    const selection = target === "club" ? undefined : visit[target];
    if (selection?.query.data) {
      selection.apply(reconcileSearchFilters(undefined, selection.query.data));
    }
  }

  return (
    <Page fullBleed>
      <PagedTabs
        selected={resource}
        onSelect={(id) => {
          if (id === "team" || id === "pool" || id === "club") {
            setResource(id);
          }
        }}
        tabs={searchTabs.map(({ id, label }) => {
          const selection = id === "club" ? undefined : visit[id];
          // Editing text does not replace an unresolved catalogue or its Retry.
          const criteria = hashKey([
            id === "club" || selection?.filters ? textKey : undefined,
            selection?.listFilterKey,
          ]);
          const canClear = !examples || hasChangedFilters(id);
          let emptyDescription =
            id === "club"
              ? "Essayez un autre nom."
              : "Essayez un autre nom ou ajustez les filtres.";
          if (examples) {
            emptyDescription = canClear
              ? "Effacez les critères pour élargir la recherche."
              : "Saisissez un nom pour lancer une recherche.";
          }
          return {
            id,
            label,
            fullHeight: true,
            resetKey: criteria,
            preview:
              searchable || examples ? (
                <SearchResultsPreview resource={id} examples={examples} />
              ) : undefined,
            content: (
              <SearchScene
                tab={tabs[id]}
                emptyDescription={emptyDescription}
                emptyAction={
                  canClear ? (
                    <Button
                      label="Effacer les critères"
                      leadingIcon={Eraser}
                      fullWidth
                      onPress={() => clearCriteria(id)}
                    />
                  ) : (
                    <Button
                      label="Rechercher"
                      leadingIcon={Search}
                      fullWidth
                      onPress={() => setFocus("q")}
                    />
                  )
                }
              />
            ),
          };
        })}
        tabBarMinHeight={
          tokens.touch.minimum + tokens.spacing.sm + searchToolbarMinHeight
        }
        renderTabBar={(tabBar) => (
          <>
            <SearchToolbar
              field={{
                ref: field.ref,
                label: "Rechercher",
                value: field.value,
                onChangeText: field.onChange,
                onBlur: field.onBlur,
                onClear: clearSearch,
                matte: true,
                error: fieldState.invalid ? searchLengthError : undefined,
              }}
              filter={
                resource !== "club" && !tabs[resource].failed
                  ? {
                      active: hasChangedFilters(resource),
                      onPress: () => {
                        visit.setEditing(resource);
                        void visit[resource].query.refetch();
                        router.push("/search/filters");
                      },
                    }
                  : undefined
              }
            />
            <View style={{ paddingTop: tokens.spacing.sm }}>{tabBar}</View>
          </>
        )}
      />
    </Page>
  );
}
