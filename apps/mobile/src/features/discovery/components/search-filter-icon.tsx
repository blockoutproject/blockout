import type { LucideIcon } from "lucide-react-native";
import { StyleSheet, View } from "react-native";
import type { SportingDivisionResponse } from "../../../../.generated/schemas/index.zod";
import { SportingLogo } from "@/features/sporting/entity-card";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** Keep the division color with the row, independently of native artwork availability. */
export function SearchFilterIcon(
  props: Readonly<
    { icon: LucideIcon } | { division: SportingDivisionResponse }
  >,
) {
  const { colors } = useTheme();
  if ("division" in props) {
    return (
      <View
        style={[
          styles.circle,
          {
            borderColor: props.division.color,
            backgroundColor: colors.logoSurface,
          },
        ]}
      >
        <SportingLogo
          kind="division"
          identity={props.division}
          size={tokens.size.media.match}
        />
      </View>
    );
  }
  const Icon = props.icon;
  return (
    <View style={[styles.circle, { borderColor: colors.border }]}>
      <Icon accessible={false} color={colors.icon} size={tokens.size.icon.lg} />
    </View>
  );
}

const styles = StyleSheet.create({
  circle: {
    width: tokens.size.media.filter,
    aspectRatio: 1,
    borderRadius: tokens.radius.full,
    borderWidth: tokens.border.subtle,
    justifyContent: "center",
    alignItems: "center",
  },
});
