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
function motionListener(
  subscribe: jest.SpiedFunction<typeof AccessibilityInfo.addEventListener>,
) {
  return subscribe.mock.calls.find(
    ([event]) => event === "reduceMotionChanged",
  )?.[1];
}

beforeEach(() => jest.mocked(useStartupReducedMotion).mockReturnValue(false));

afterEach(async () => {
  await cleanup();
  jest.restoreAllMocks();
});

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
      .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
      .mockReturnValue(initial.promise);
    const subscribe = jest.spyOn(AccessibilityInfo, "addEventListener");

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
    await act(() => motionListener(subscribe)?.(startupReduced));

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

  jest
    .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
    .mockResolvedValue(false);
  const subscribe = jest.spyOn(AccessibilityInfo, "addEventListener");
  await render(
    <ThemeProvider>
      <SheetDestination />
    </ThemeProvider>,
  );
  expect(screen.getByText("formSheet default")).toBeOnTheScreen();

  // When
  await act(() => motionListener(subscribe)?.(true));

  // Then
  expect(screen.getByText("formSheet none")).toBeOnTheScreen();
});

it("keeps a live native change when the initial preference read finishes late", async () => {
  // Given
  const initial = Promise.withResolvers<boolean>();
  jest
    .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
    .mockReturnValue(initial.promise);
  const subscribe = jest.spyOn(AccessibilityInfo, "addEventListener");
  await render(
    <ThemeProvider>
      <MotionPreference />
      <MotionPreference />
    </ThemeProvider>,
  );
  const changeMotion = motionListener(subscribe);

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

it("reads each preference once per iOS theme tree and releases both listeners", async () => {
  // Given
  const initial = Promise.withResolvers<boolean>();
  const motion = jest
    .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
    .mockReturnValue(initial.promise);
  const transparency = jest.spyOn(
    AccessibilityInfo,
    "isReduceTransparencyEnabled",
  );
  const remove = jest.fn();
  const subscribe = jest
    .spyOn(AccessibilityInfo, "addEventListener")
    .mockImplementation((event) => ({ remove: () => remove(event) }));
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
  expect(motion).toHaveBeenCalledTimes(1);
  expect(transparency).toHaveBeenCalledTimes(1);
  expect(subscribe).toHaveBeenCalledTimes(2);
  expect(remove).toHaveBeenCalledWith("reduceMotionChanged");
  expect(remove).toHaveBeenCalledWith("reduceTransparencyChanged");
});

it("keeps the startup preference when the native read fails", async () => {
  // Given
  jest
    .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
    .mockRejectedValue(new Error("Native unavailable"));

  // When
  await render(
    <ThemeProvider>
      <MotionPreference />
    </ThemeProvider>,
  );

  // Then
  expect(screen.getByText("Animated")).toBeOnTheScreen();
});
