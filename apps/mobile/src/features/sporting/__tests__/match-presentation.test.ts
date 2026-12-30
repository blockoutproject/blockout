import { matchStatusLabel } from "../model/match-presentation";
import { matchDetail } from "../test-support/consultation-data";

it.each([
  ["upcoming", undefined, "À venir"],
  ["completed", undefined, "Résultat indisponible"],
  ["completed", "final", "Terminé"],
  ["upcoming", "provisional", "Score provisoire"],
  ["completed", "unconfirmed", "Résultat non confirmé"],
] as const)(
  "labels a %s match with a %s result as %s",
  (category, state, expected) => {
    // Given
    const match = matchDetail().match;
    match.category = category;
    if (state) {
      match.result = { state, observedAt: match.schedule.observedAt };
    }

    // When
    const label = matchStatusLabel(match);

    // Then
    expect(label).toBe(expected);
  },
);
