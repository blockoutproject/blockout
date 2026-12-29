import { PageList } from "@/shared/components/page-list";
import { pageContentStyle } from "@/shared/components/page";
import { BottomContentSpacer } from "@/shared/components/bottom-content-inset";
import { StyleSheet, Text, View } from "react-native";
import type { ReactElement, ReactNode } from "react";
import type { ContentReveal } from "@/shared/components/content-reveal";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import {
  SportingRow,
  SportingRowSeparator,
  SportingRowsLoading,
} from "@/features/sporting/sporting-row";
import {
  sportingRowKey,
  type SportingRowData,
} from "@/features/sporting/sporting-row-data";

export interface SearchResultsProps {
  items: readonly SportingRowData[];
  loading: boolean;
  reveal: ContentReveal;
  examples?: boolean;
  heading?: ReactElement;
  emptyComponent?: ReactElement | null;
  continuation?: ReactNode;
  onEndReached?: () => void;
  /** Routes a selected identity through the scene's existing sporting-opening owner. */
  onOpen(kind: SportingRowData["kind"], id: string): void;
}

/** Keeps results and their structural feedback in the same list viewport. */
export function SearchResults({
  items,
  loading,
  reveal,
  examples = false,
  heading,
  emptyComponent,
  continuation,
  onEndReached,
  onOpen,
}: Readonly<SearchResultsProps>) {
  const hasItems = items.length > 0;
  return (
    <PageList
      reveal={{ presentation: reveal }}
      maintainVisibleContentPosition={{ size: false, data: true }}
      accessibilityRole={hasItems ? "list" : undefined}
      accessibilityLabel={
        hasItems
          ? examples
            ? "Exemples"
            : "Résultats de recherche"
          : undefined
      }
      alwaysBounceVertical={hasItems}
      onEndReached={onEndReached}
      ListHeaderComponent={heading}
      loadingFeedback={{
        active: loading,
        content: <SearchResultsLoading />,
      }}
      ListEmptyComponent={emptyComponent}
      ListFooterComponent={
        <>
          {continuation}
          <BottomContentSpacer />
        </>
      }
      data={items}
      keyExtractor={sportingRowKey}
      getItemType={(item) => item.kind}
      recycleItems
      keyboardShouldPersistTaps="handled"
      keyboardDismissMode="on-drag"
      contentContainerStyle={heading ? pageContentStyle : styles.withoutHeading}
      ItemSeparatorComponent={SportingRowSeparator}
      renderItem={({ item }) => <SportingRow {...item} onOpen={onOpen} />}
    />
  );
}

function SearchResultsLoading() {
  return <SportingRowsLoading label="Chargement des résultats" />;
}

/** Reserves the same heading and row geometry before the selected scene starts its read. */
export function SearchResultsPreview({
  examples,
}: Readonly<{ examples: boolean }>) {
  return (
    <View style={pageContentStyle}>
      <SearchHeading examples={examples} />
      <SearchResultsLoading />
    </View>
  );
}

/** Labels available examples/results; an absent count represents a pending first read. */
export interface SearchHeadingProps {
  count?: number;
  examples?: boolean;
}

export function SearchHeading({
  count,
  examples = false,
}: Readonly<SearchHeadingProps>) {
  const { colors } = useTheme();
  let title = "Résultats";
  if (examples) {
    title = "Exemples";
  } else if (count !== undefined) {
    const plural = count === 1 ? "" : "s";
    title = `${count} résultat${plural} chargé${plural}`;
  }
  return (
    <View style={styles.heading}>
      <Text
        accessibilityRole="header"
        accessibilityLiveRegion="polite"
        style={[tokens.typography.navigation, { color: colors.text }]}
      >
        {title}
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  withoutHeading: { ...pageContentStyle, paddingTop: 0 },
  heading: {
    minHeight: tokens.layout.search.headingMinHeight,
    justifyContent: "center",
    marginBottom: tokens.layout.content.start,
  },
});
