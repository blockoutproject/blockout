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
  const fallbackLabel = seasonId ? "Saison" : "Toutes saisons";
  const label = !options
    ? "Saison"
    : (options.seasons.find((season) => season.id === seasonId)?.label ??
      fallbackLabel);
  return (
    <SeasonSelector
      label={label}
      accessibilityLabel="Saison des suivis"
      disabled={disabled}
      onPress={onPress}
    />
  );
}
