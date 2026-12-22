import {
  CalendarDays,
  Trophy,
  UsersRound,
  Volleyball,
  type LucideIcon,
} from "lucide-react-native";
import { StyleSheet, View } from "react-native";
import type { SportingDivisionResponse } from "../../../../.generated/schemas/index.zod";
import { SportingLogo } from "@/features/sporting/entity-card";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";

/** The filter sheet and the corresponding choices use the same accessible names. */
export const filterCriteria = {
  seasonId: {
    title: "Saison",
    icon: CalendarDays,
    unrestricted: "Toutes les saisons",
  },
  divisionId: {
    title: "Division",
    icon: Trophy,
    unrestricted: "Tout afficher",
  },
  format: { title: "Format", icon: Volleyball, unrestricted: "Tout afficher" },
  gender: { title: "Genre", icon: UsersRound, unrestricted: "Tout afficher" },
};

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
            borderColor:
              props.division.color + tokens.sporting.divisionRingAlpha,
            borderWidth: tokens.border.medium,
            backgroundColor: colors.logoSurface,
          },
        ]}
      >
        <SportingLogo
          kind="division"
          identity={props.division}
          size={tokens.size.media.division}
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
