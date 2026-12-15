import { zodResolver } from "@hookform/resolvers/zod";
import { useLocalSearchParams, useRouter } from "expo-router";
import { Plus } from "lucide-react-native";
import { Controller, useForm, useWatch } from "react-hook-form";
import {
  AccessFeedback,
  isAccessLoading,
} from "@/features/access/components/access-feedback";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { DataRefreshControl } from "@/shared/components/data-refresh-control";
import { IconButton } from "@/shared/components/icon-button";
import { ListEmptyState } from "@/shared/components/list-empty-state";
import { ListSeparator } from "@/shared/components/list-separator";
import { Page, pageContentStyle } from "@/shared/components/page";
import { PageHeader } from "@/shared/components/page-header";
import { PageFlatList } from "@/shared/components/page-list";
import { PageReadState } from "@/shared/components/page-read-state";
import { hasReadError, ReadFeedback } from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";
import { SearchField } from "@/shared/components/search-field";
import {
  SearchToolbar,
  searchToolbarMinHeight,
} from "@/shared/components/search-toolbar";
import { searchKey } from "@/shared/forms/search-key";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { useDivisions } from "../api/classification";
import { DivisionCard, DivisionsLoading } from "../components/division-card";
import { divisionSearchValues } from "../forms/division-search-values";
import { divisionStatusFromParam } from "../model/division-status";
import {
  divisionSearchSchema,
  type DivisionSearchValues,
} from "../schemas/division-search-schema";

const loading = <DivisionsLoading />;

export function DivisionsScreen() {
  const { authority, query } = useDivisions();
  const { colors } = useTheme();
  const router = useRouter();
  const params = useLocalSearchParams<{ status?: string }>();
  const status = divisionStatusFromParam(params.status);
  const active = status === "active";
  const { control, reset } = useForm<DivisionSearchValues>({
    resolver: zodResolver(divisionSearchSchema),
    defaultValues: divisionSearchValues(),
    mode: "onChange",
  });
  const search = searchKey(useWatch({ control, name: "search" }));
  const canCreate = authority.permissions?.manageDivisionLifecycle === true;
  const canEdit =
    canCreate || authority.permissions?.manageSportingPresentation === true;
  const failed = hasReadError(query);
  const items =
    query.data?.items.filter(
      (division) =>
        division.active === active && searchKey(division.name).includes(search),
    ) ?? [];
  const header = (
    <PageHeader
      title="Divisions"
      action={
        canCreate && (
          <IconButton
            surface="header"
            label="Créer une division"
            onPress={() => router.push("/administration/divisions/new")}
          >
            <Plus
              accessible={false}
              size={tokens.size.icon.lg}
              color={colors.icon}
            />
          </IconButton>
        )
      }
    />
  );

  function refresh() {
    return query.refetch({ cancelRefetch: false });
  }

  function clearSearch() {
    reset(divisionSearchValues());
  }

  function clearCriteria() {
    clearSearch();
    if (!active) {
      router.setParams({ status: "active" });
    }
  }

  if (!authority.enabled) {
    return (
      <Page header={<PageHeader title="Divisions" />}>
        <PageReadState pending={isAccessLoading(authority)}>
          <AccessFeedback {...authority} loadingContent={loading} />
        </PageReadState>
      </Page>
    );
  }

  const hasCriteria = !!search || !active;

  return (
    <Page
      header={
        <>
          {header}
          <SearchToolbar
            filter={{
              active: !active,
              onPress: () =>
                router.push({
                  pathname: "/administration/divisions/filters",
                  params: { status },
                }),
            }}
          >
            <Controller
              control={control}
              name="search"
              render={({ field, fieldState }) => (
                <SearchField
                  ref={field.ref}
                  label="Rechercher une division"
                  placeholder="Rechercher une division…"
                  value={field.value}
                  autoCorrect={false}
                  returnKeyType="search"
                  onChangeText={field.onChange}
                  onBlur={field.onBlur}
                  onClear={clearSearch}
                  error={fieldState.error?.message}
                />
              )}
            />
          </SearchToolbar>
        </>
      }
      headerMinHeight={tokens.layout.header + searchToolbarMinHeight}
    >
      {failed || query.isPending ? (
        <PageReadState pending={!failed}>
          <ReadFeedback query={query} loadingContent={loading} />
        </PageReadState>
      ) : (
        <PageFlatList
          key={`${status}:${search}`}
          alwaysBounceVertical={items.length > 0}
          refreshControl={
            items.length > 0 && authority.sessionStatus === "authenticated" ? (
              <DataRefreshControl
                onRefresh={refresh}
                fetching={query.isFetching}
              />
            ) : undefined
          }
          keyboardShouldPersistTaps="handled"
          keyboardDismissMode="on-drag"
          data={items}
          keyExtractor={(division) => division.id}
          contentContainerStyle={items.length ? pageContentStyle : undefined}
          ItemSeparatorComponent={ListSeparator}
          ListFooterComponent={BottomContentSpacer}
          ListEmptyComponent={
            <ScreenState>
              <ListEmptyState
                title={
                  hasCriteria
                    ? "Aucune division pour ces critères"
                    : "Pas de division active"
                }
                query={query}
                onClearCriteria={hasCriteria ? clearCriteria : undefined}
              />
            </ScreenState>
          }
          renderItem={({ item }) => (
            <DivisionCard
              division={item}
              onPress={
                canEdit
                  ? () =>
                      router.push({
                        pathname: "/administration/divisions/[id]",
                        params: { id: item.id },
                      })
                  : undefined
              }
            />
          )}
        />
      )}
    </Page>
  );
}
