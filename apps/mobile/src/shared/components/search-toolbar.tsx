import type { ComponentProps } from "react";
import { Keyboard, StyleSheet, View, type ViewProps } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { FieldMessage } from "./field-message";
import { FilterButton } from "./filter-button";
import { SearchField, type SearchFieldProps } from "./search-field";

/** Reserve space in measured page headers and tab rails before the toolbar lays out. */
export const searchToolbarMinHeight =
  tokens.spacing.sm + tokens.size.control.default;

interface SearchToolbarProps extends Omit<SearchFieldProps, "surface"> {
  variant?: "search";
  filter?: Pick<ComponentProps<typeof FilterButton>, "active" | "onPress">;
  toolbarStyle?: ViewProps["style"];
}

/** Keep the action centered on the field as text grows. Validation has its own row. */
export function SearchToolbar({
  variant,
  filter,
  toolbarStyle,
  ...field
}: Readonly<SearchToolbarProps>) {
  const search = variant === "search";
  return (
    <View style={[styles.toolbar, search && styles.search, toolbarStyle]}>
      <View style={[styles.row, search && styles.searchRow]}>
        <SearchField {...field} surface={search ? "matte" : undefined} />
        {filter && (
          <FilterButton
            active={filter.active}
            surface={search ? "search" : "header"}
            onPress={() => {
              Keyboard.dismiss();
              filter.onPress();
            }}
          />
        )}
      </View>
      <FieldMessage
        error={field.error}
        disabled={field.readOnly ?? field.editable === false}
      />
    </View>
  );
}

const styles = StyleSheet.create({
  toolbar: {
    gap: tokens.layout.form.labelGap,
    paddingHorizontal: tokens.spacing.screen,
    paddingTop: tokens.spacing.sm,
  },
  search: { paddingHorizontal: tokens.layout.search.headerInset },
  row: {
    flexDirection: "row",
    alignItems: "center",
    gap: tokens.spacing.sm,
  },
  searchRow: { gap: tokens.layout.search.gap },
});
