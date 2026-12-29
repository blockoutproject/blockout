import {
  Keyboard,
  StyleSheet,
  View,
  type StyleProp,
  type ViewStyle,
} from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { FilterButton } from "./filter-button";
import { FieldMessage } from "./field-message";
import {
  isSearchDisabled,
  SearchField,
  type SearchFieldProps,
} from "./search-field";

/** Reserve space in measured page headers and tab rails before the toolbar lays out. */
export const searchToolbarMinHeight =
  tokens.spacing.sm + tokens.size.control.default;

/** Keep validation below both controls so it cannot move the filter action. */
export function SearchToolbar({
  field,
  filter,
  style,
}: Readonly<{
  field: SearchFieldProps;
  filter?: { active: boolean; onPress: () => void };
  style?: StyleProp<ViewStyle>;
}>) {
  return (
    <View style={[styles.toolbar, style]}>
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
