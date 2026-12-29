import {
  Children,
  Fragment,
  isValidElement,
  type PropsWithChildren,
} from "react";
import { StyleSheet, Text, View } from "react-native";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { Surface } from "./surface";

/** Reuses the basic-list divider in grouped content and virtualized lists without owning row behavior. */
export function EntryGroupSeparator() {
  const { colors } = useTheme();
  return (
    <View style={[styles.separator, { backgroundColor: colors.border }]} />
  );
}

/** The heading gap belongs to the section, independently of the number of visible rows. */
export function EntrySection({
  title,
  children,
}: Readonly<PropsWithChildren<{ title: string }>>) {
  const { colors } = useTheme();
  return (
    <View>
      <Text
        accessibilityRole="header"
        style={[styles.title, { color: colors.text }]}
      >
        {title}
      </Text>
      {children}
    </View>
  );
}

/** Insets the separators horizontally while the actual rows supply their own vertical padding. */
export function EntryGroup({
  children,
  raised = false,
}: Readonly<PropsWithChildren<{ raised?: boolean }>>) {
  return (
    <Surface raised={raised} style={styles.group}>
      {Children.toArray(children).map((child, index) => (
        <Fragment key={isValidElement(child) ? child.key : undefined}>
          {index > 0 && <EntryGroupSeparator />}
          {child}
        </Fragment>
      ))}
    </Surface>
  );
}

const styles = StyleSheet.create({
  title: {
    ...tokens.typography.section,
    marginBottom: tokens.layout.section.titleGap,
  },
  group: { padding: 0, paddingHorizontal: tokens.spacing.md, gap: 0 },
  separator: { height: tokens.border.thin },
});
