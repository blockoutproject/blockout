import { render, screen, userEvent } from "@testing-library/react-native";
import { ChevronRight } from "lucide-react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { appearanceColors, tokens } from "@/shared/theme/tokens";
import { Button } from "../button";
import { SeasonSelector } from "../season-selector";
import { TextAction } from "../text-action";

it("announces one complete action independently of its decorative glyph", async () => {
  // Given
  const onPress = jest.fn();
  const user = userEvent.setup();
  const label = "Enregistrer les modifications de cette compétition";
  await render(
    <ThemeProvider>
      <Button label={label} onPress={onPress} trailingIcon={ChevronRight} />
    </ThemeProvider>,
  );

  // When
  await user.press(screen.getByRole("button", { name: label }));

  // Then
  expect(onPress).toHaveBeenCalledTimes(1);
  expect(screen.getAllByRole("button")).toHaveLength(1);
});

it.each([
  { disabled: true, loading: false },
  { disabled: false, loading: true },
  { disabled: true, loading: true },
])("prevents activation while unavailable: %j", async (state) => {
  // Given
  const onPress = jest.fn();
  const user = userEvent.setup();
  await render(
    <ThemeProvider>
      <Button label="Enregistrer" onPress={onPress} {...state} />
    </ThemeProvider>,
  );

  // When
  const action = screen.getByRole("button", {
    name: "Enregistrer",
    disabled: true,
    busy: state.loading,
  });
  await user.press(action);

  // Then
  expect(onPress).not.toHaveBeenCalled();
});

it.each([
  { name: "plain button", Action: Button, trailingIcon: undefined },
  { name: "button with a glyph", Action: Button, trailingIcon: ChevronRight },
  { name: "text action", Action: TextAction, trailingIcon: undefined },
])(
  "shows a single progress indicator on a pending $name",
  async ({ Action, trailingIcon }) => {
    // Given
    const label = "Enregistrer";
    await render(
      <Action
        label={label}
        onPress={jest.fn()}
        trailingIcon={trailingIcon}
        loading
      />,
      { wrapper: ThemeProvider },
    );

    // When
    const action = screen.getByRole("button", { name: label, busy: true });

    // Then
    expect(action).toBeDisabled();
    expect(
      screen.getByTestId("action-progress", { includeHiddenElements: true }),
    ).toBeOnTheScreen();
    expect(screen.queryByTestId("action-progress")).toBeNull();
    expect(screen.getByText(label)).toHaveStyle({
      opacity: trailingIcon ? 1 : 0,
    });
  },
);

it("preserves the compact touch slot and full contrast of a pending secondary action", async () => {
  // Given
  const label = "Modifier la présentation de cette compétition régionale";
  await render(
    <ThemeProvider>
      <Button
        label={label}
        onPress={jest.fn()}
        variant="secondary"
        size="compact"
        loading
        disabled
      />
    </ThemeProvider>,
  );

  // When
  const action = screen.getByRole("button", {
    name: label,
    busy: true,
    disabled: true,
  });
  const text = screen.getByText(label);

  // Then
  expect(action).toHaveStyle({ minHeight: tokens.touch.minimum });
  expect(text.parent).toHaveStyle({
    opacity: 1,
    minHeight: tokens.size.control.compact,
    backgroundColor: appearanceColors.light.surface,
    borderWidth: tokens.border.thin,
    borderColor: appearanceColors.light.border,
  });
  expect(text).not.toHaveProp("numberOfLines");
});

it("shares the secondary finish with the season value without shrinking its touch target", async () => {
  const onPress = jest.fn();
  await render(
    <ThemeProvider>
      <SeasonSelector
        label="2026/2027"
        accessibilityLabel="Saison"
        onPress={onPress}
      />
      <Button variant="secondary" label="Annuler" onPress={jest.fn()} />
    </ThemeProvider>,
  );
  const target = screen.getByRole("button", { name: "Saison" });
  expect(target).toHaveAccessibilityValue({ text: "2026/2027" });
  expect(target).toHaveStyle({ minHeight: tokens.touch.minimum });
  expect(screen.getByText("2026/2027").parent).toHaveStyle({
    ...appearanceColors.light.action.secondary,
    minHeight: tokens.size.control.season,
  });
  expect(screen.getByText("Annuler").parent).toHaveStyle(
    appearanceColors.light.action.secondary,
  );
  await userEvent.setup().press(target);
  expect(onPress).toHaveBeenCalledTimes(1);
});
