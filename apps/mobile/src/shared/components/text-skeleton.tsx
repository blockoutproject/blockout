import { StyleSheet, Text, View, type DimensionValue } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { Skeleton } from "./skeleton";

const textRoles = {
  metadata: { font: tokens.typography.metadata, ink: 8 },
  section: { font: tokens.typography.section, ink: 12 },
  label: { font: tokens.typography.label, ink: 9 },
  body: { font: tokens.typography.body, ink: 10 },
  navigation: { font: tokens.typography.navigation, ink: 11 },
  title: { font: tokens.typography.title, ink: 13 },
  heading: { font: tokens.typography.heading, ink: 14 },
  sportingTitle: { font: tokens.typography.sportingTitle, ink: 26 },
  date: { font: tokens.typography.headingXl, ink: 23 },
};

/** A nonbreaking space lets native text handle pixel rounding and nonlinear font scaling. */
export function TextSkeleton({
  role = "body",
  width = "100%",
}: Readonly<{ role?: keyof typeof textRoles; width?: DimensionValue }>) {
  const { font, ink } = textRoles[role];
  return (
    <View aria-hidden style={{ width, maxWidth: "100%" }}>
      <Text accessible={false} style={font}>
        {"\u00a0"}
      </Text>
      <View style={styles.bar}>
        <Skeleton height={`${(ink / font.lineHeight) * 100}%`} />
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  bar: { ...StyleSheet.absoluteFill, justifyContent: "center" },
});
