import { act, render, screen, userEvent } from "@testing-library/react-native";
import {
  isGlassEffectAPIAvailable,
  isLiquidGlassAvailable,
  type GlassViewProps,
} from "expo-glass-effect";
import { AccessibilityInfo } from "react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { Button } from "../button";
import { FilterButton } from "../filter-button";

jest.mock("expo-glass-effect", () => {
  const { View } =
    jest.requireActual<typeof import("react-native")>("react-native");
  return {
    isLiquidGlassAvailable: jest.fn(),
    isGlassEffectAPIAvailable: jest.fn(),
    GlassView: ({ isInteractive, ...props }: GlassViewProps) => (
      <View {...props} testID={isInteractive ? "interactive-glass" : "glass"} />
    ),
  };
});

afterEach(() => jest.restoreAllMocks());

it("keeps one active Filters action when Reduce Transparency changes", async () => {
  // Given
  jest.mocked(isLiquidGlassAvailable).mockReturnValue(true);
  jest.mocked(isGlassEffectAPIAvailable).mockReturnValue(true);
  jest
    .spyOn(AccessibilityInfo, "isReduceTransparencyEnabled")
    .mockResolvedValue(false);
  const subscribe = jest.spyOn(AccessibilityInfo, "addEventListener");
  const user = userEvent.setup();
  const open = jest.fn();
  await render(<FilterButton surface="search" active onPress={open} />, {
    wrapper: ThemeProvider,
  });
  expect(
    screen.getByTestId("interactive-glass", { includeHiddenElements: true }),
  ).toBeOnTheScreen();

  // When
  const onChange = subscribe.mock.calls.find(
    ([event]) => event === "reduceTransparencyChanged",
  )?.[1];
  await act(() => onChange?.(true));
  await user.press(
    screen.getByRole("button", { name: "Filtres actifs", selected: true }),
  );

  // Then
  expect(
    screen.queryByTestId(/glass/, { includeHiddenElements: true }),
  ).toBeNull();
  expect(screen.getAllByRole("button")).toHaveLength(1);
  expect(open).toHaveBeenCalledTimes(1);
});

it.each([
  { liquid: true, api: true, reduced: false, glass: true },
  { liquid: false, api: true, reduced: false, glass: false },
  { liquid: true, api: false, reduced: false, glass: false },
  { liquid: true, api: true, reduced: true, glass: false },
])(
  "allows glass only on an eligible Reset action: %j",
  async ({ liquid, api, reduced, glass }) => {
    // Given
    jest.mocked(isLiquidGlassAvailable).mockReturnValue(liquid);
    jest.mocked(isGlassEffectAPIAvailable).mockReturnValue(api);
    jest
      .spyOn(AccessibilityInfo, "isReduceTransparencyEnabled")
      .mockResolvedValue(reduced);
    const reset = jest.fn();
    const user = userEvent.setup();
    await render(
      <ThemeProvider>
        <Button
          surface="search"
          variant="secondary"
          label="Réinitialiser"
          onPress={reset}
        />
        <Button surface="search" label="Appliquer" onPress={jest.fn()} />
        <Button variant="secondary" label="Annuler" onPress={jest.fn()} />
      </ThemeProvider>,
    );

    // When
    await user.press(screen.getByRole("button", { name: "Réinitialiser" }));

    // Then
    expect(reset).toHaveBeenCalledTimes(1);
    expect(screen.getAllByRole("button")).toHaveLength(3);
    expect(screen.queryAllByTestId(/glass/)).toHaveLength(glass ? 1 : 0);
    if (glass) {
      expect(screen.getByTestId("interactive-glass")).toHaveTextContent(
        "Réinitialiser",
      );
    }
  },
);
