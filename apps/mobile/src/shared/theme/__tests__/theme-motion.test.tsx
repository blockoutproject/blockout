import { cleanup, act, render, screen } from "@testing-library/react-native";
import { AccessibilityInfo, Text } from "react-native";
import { useReducedMotion as useStartupReducedMotion } from "react-native-reanimated";
import { useSheetScreenOptions } from "@/shared/components/sheet";
import { ThemeProvider, useTheme } from "../theme-provider";

jest.mock("react-native-reanimated", () => ({
  __esModule: true,
  ...jest.requireActual("react-native-reanimated"),
  useReducedMotion: jest.fn(),
}));

function MotionPreference() {
  const { reducedMotion } = useTheme();
  return <Text>{reducedMotion ? "Static" : "Animated"}</Text>;
}

/** The Jest preset replaces the native event emitter. Use the actual subscription's handler. */
function motionListener() {
  return jest
    .mocked(AccessibilityInfo.addEventListener)
    .mock.calls.find(([event]) => event === "reduceMotionChanged")?.[1];
}

beforeEach(() => jest.mocked(useStartupReducedMotion).mockReturnValue(false));

afterEach(cleanup);

it.each([
  { startupReduced: true, first: "Static", current: "Animated" },
  { startupReduced: false, first: "Animated", current: "Static" },
])(
  "uses the $first startup preference until native values arrive",
  async ({ startupReduced, first, current }) => {
    // Given
    jest.mocked(useStartupReducedMotion).mockReturnValue(startupReduced);
    const initial = Promise.withResolvers<boolean>();
    jest
      .mocked(AccessibilityInfo.isReduceMotionEnabled)
      .mockReturnValueOnce(initial.promise);

    // When
    await render(
      <ThemeProvider>
        <MotionPreference />
      </ThemeProvider>,
    );

    // Then
    expect(screen.getByText(first)).toBeOnTheScreen();

    // When
    await act(() => initial.resolve(!startupReduced));

    // Then
    expect(screen.getByText(current)).toBeOnTheScreen();

    // When
    await act(() => motionListener()?.(startupReduced));

    // Then
    expect(screen.getByText(first)).toBeOnTheScreen();
  },
);

it("keeps the native form sheet while updating its animation from the system setting", async () => {
  // Given
  function SheetDestination() {
    const { presentation, animation } = useSheetScreenOptions();
    return <Text>{`${presentation} ${animation}`}</Text>;
  }

  await render(
    <ThemeProvider>
      <SheetDestination />
    </ThemeProvider>,
  );
  expect(screen.getByText("formSheet default")).toBeOnTheScreen();

  // When
  await act(() => motionListener()?.(true));

  // Then
  expect(screen.getByText("formSheet none")).toBeOnTheScreen();
});

it("keeps a live native change when the initial preference read finishes late", async () => {
  // Given
  const initial = Promise.withResolvers<boolean>();
  jest
    .mocked(AccessibilityInfo.isReduceMotionEnabled)
    .mockReturnValueOnce(initial.promise);
  await render(
    <ThemeProvider>
      <MotionPreference />
      <MotionPreference />
    </ThemeProvider>,
  );
  const changeMotion = motionListener();

  // When
  await act(() => changeMotion?.(true));
  await act(async () => initial.resolve(false));

  // Then
  expect(screen.getAllByText("Static")).toHaveLength(2);

  // When
  await act(() => changeMotion?.(false));

  // Then
  expect(screen.getAllByText("Animated")).toHaveLength(2);
});

it("reads and listens once per mounted theme tree and releases its listener", async () => {
  // Given
  const initial = Promise.withResolvers<boolean>();
  const read = jest
    .mocked(AccessibilityInfo.isReduceMotionEnabled)
    .mockReturnValueOnce(initial.promise);
  const remove = jest.fn();
  const subscribe = jest
    .mocked(AccessibilityInfo.addEventListener)
    .mockReturnValueOnce({ remove });
  const view = await render(
    <ThemeProvider>
      <MotionPreference />
      <MotionPreference />
    </ThemeProvider>,
  );

  // When
  await view.unmount();
  await act(async () => initial.resolve(false));

  // Then
  expect(read).toHaveBeenCalledTimes(1);
  expect(
    subscribe.mock.calls.filter(([event]) => event === "reduceMotionChanged"),
  ).toHaveLength(1);
  expect(remove).toHaveBeenCalledTimes(1);
});

it("keeps the startup preference when the native read fails", async () => {
  // Given
  jest
    .mocked(AccessibilityInfo.isReduceMotionEnabled)
    .mockRejectedValueOnce(new Error("Native unavailable"));

  // When
  await render(
    <ThemeProvider>
      <MotionPreference />
    </ThemeProvider>,
  );

  // Then
  expect(screen.getByText("Animated")).toBeOnTheScreen();
});
