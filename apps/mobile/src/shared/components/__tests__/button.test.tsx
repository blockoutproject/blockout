import { render, screen, userEvent } from "@testing-library/react-native";
import { ChevronRight } from "lucide-react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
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

it("keeps a pending compact selection checked and unavailable", async () => {
  // Given
  const onPress = jest.fn();
  const user = userEvent.setup();
  await render(
    <Button
      label="Suivi"
      onPress={onPress}
      variant="secondary"
      size="compact"
      selected
      loading
    />,
    { wrapper: ThemeProvider },
  );

  // When
  const action = screen.getByRole("button", {
    name: "Suivi",
    selected: true,
    busy: true,
  });
  await user.press(action);

  // Then
  expect(action).toBeDisabled();
  expect(onPress).not.toHaveBeenCalled();
});

it.each([
  { disabled: false, openings: 1 },
  { disabled: true, openings: 0 },
])(
  "announces the current season and respects availability (disabled=$disabled)",
  async ({ disabled, openings }) => {
    // Given
    const onPress = jest.fn();
    const user = userEvent.setup();
    await render(
      <SeasonSelector
        label="2026/2027"
        accessibilityLabel="Saison"
        disabled={disabled}
        onPress={onPress}
      />,
      { wrapper: ThemeProvider },
    );

    // When
    const target = screen.getByRole("button", { name: "Saison", disabled });
    await user.press(target);

    // Then
    expect(target).toHaveAccessibilityValue({ text: "2026/2027" });
    expect(onPress).toHaveBeenCalledTimes(openings);
  },
);
