import type { FollowOptionsResponse } from "../../../../.generated/schemas/index.zod";
import { SeasonSelector } from "@/shared/components/season-selector";

/** Controlled season trigger; its caller owns navigation and the sole accepted personal-space choice. */
export interface PersonalSeasonSelectorProps {
  options?: FollowOptionsResponse;
  seasonId?: string;
  disabled?: boolean;
  onPress: () => void;
}

/** Adapts personal labels to the shared trigger. */
export function PersonalSeasonSelector({
  options,
  seasonId,
  disabled = false,
  onPress,
}: Readonly<PersonalSeasonSelectorProps>) {
  const all = !!options && !seasonId;
  const label = all
    ? "Toutes les saisons"
    : (options?.seasons.find((season) => season.id === seasonId)?.label ??
      "Saison");
  return (
    <SeasonSelector
      label={label}
      compactLabel={
        all ? "Toutes" : label.replace(/^(\d{4})\/\d{2}(\d{2})$/, "$1/$2")
      }
      accessibilityLabel="Saison des suivis"
      disabled={disabled}
      onPress={onPress}
    />
  );
}
