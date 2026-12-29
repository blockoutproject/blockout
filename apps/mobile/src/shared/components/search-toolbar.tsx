import type { PropsWithChildren, ReactNode } from "react";
import { Keyboard, StyleSheet, View } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { FilterButton } from "./filter-button";
import { FieldMessage } from "./field-message";
import { Page } from "./page";
import { PagedTabs, type PagedTabsProps } from "./paged-tabs";
import {
  isSearchDisabled,
  SearchField,
  type SearchFieldProps,
} from "./search-field";

/** Reserve space in measured page headers and tab rails before the toolbar lays out. */
const searchToolbarMinHeight = tokens.spacing.sm + tokens.size.control.default;

/** Reserve the title and any source-owned controls until Page measures their actual height. */
export function SearchPage({
  header,
  toolbar,
  children,
}: Readonly<PropsWithChildren<{ header: ReactNode; toolbar: ReactNode }>>) {
  return (
    <Page
      header={
        <>
          {header}
          {toolbar}
        </>
      }
      headerMinHeight={
        tokens.layout.header + (toolbar ? searchToolbarMinHeight : 0)
      }
    >
      {children}
    </Page>
  );
}

/** Measure the optional search row and the rail together, above every scene and preview. */
export function SearchTabs({
  toolbar,
  tabs,
  ...props
}: Readonly<
  Pick<PagedTabsProps, "header" | "selected" | "onSelect" | "tabs"> & {
    toolbar: ReactNode;
  }
>) {
  return (
    <PagedTabs
      {...props}
      tabs={tabs.map((tab) => ({ ...tab, fullHeight: true }))}
      tabBarMinHeight={
        tokens.touch.minimum +
        (toolbar ? searchToolbarMinHeight + tokens.spacing.sm : 0)
      }
      renderTabBar={(rail) => (
        <View style={styles.tabs}>
          {toolbar}
          {rail}
        </View>
      )}
    />
  );
}

/** Keep validation below both controls so it cannot move the filter action. */
export function SearchToolbar({
  field,
  filter,
}: Readonly<{
  field: SearchFieldProps;
  filter?: { active: boolean; onPress: () => void };
}>) {
  return (
    <View style={styles.toolbar}>
      <View style={styles.row}>
        <View style={styles.search}>
          <SearchField {...field} />
        </View>
        {filter && (
          <FilterButton
            active={filter.active}
            onPress={() => {
              Keyboard.dismiss();
              filter.onPress();
            }}
          />
        )}
      </View>
      <FieldMessage error={field.error} disabled={isSearchDisabled(field)} />
    </View>
  );
}

const styles = StyleSheet.create({
  tabs: { gap: tokens.spacing.sm },
  toolbar: {
    gap: tokens.layout.form.labelGap,
    paddingHorizontal: tokens.spacing.screen,
    paddingTop: tokens.spacing.sm,
  },
  row: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  search: { flex: 1, minWidth: 0 },
});
