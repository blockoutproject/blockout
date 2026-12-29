import { act, cleanup, renderHook } from "@testing-library/react-native";
import { Accelerometer } from "expo-sensors";
import { AppState, Platform } from "react-native";
import { useShake } from "../use-shake";

jest.mock("expo-sensors", () => ({
  Accelerometer: {
    isAvailableAsync: jest.fn(),
    setUpdateInterval: jest.fn(),
    addListener: jest.fn(),
  },
}));

const sensor = jest.mocked(Accelerometer);
const originalState = AppState.currentState;
const remove = jest.fn();

beforeEach(() => {
  AppState.currentState = "active";
  sensor.isAvailableAsync.mockResolvedValue(true);
  sensor.addListener.mockReturnValue({ remove });
});

afterEach(async () => {
  await cleanup();
  AppState.currentState = originalState;
  jest.restoreAllMocks();
  jest.clearAllMocks();
});

/** Drive the native listener with synthetic acceleration in g and timestamps in seconds. */
function move(timestamp: number, x: number) {
  const listener = sensor.addListener.mock.calls.at(-1)![0];
  listener({ timestamp, x, y: 0, z: 1 });
}

it("reports one deliberate shake per burst without exposing measurements", async () => {
  // Given
  const report = jest.fn();
  await renderHook(() => useShake(true, report));

  // When
  move(1, 2.4);
  move(1.2, -2.6);
  move(1.4, 2.8);
  move(1.6, -2.6);
  move(1.8, 2.5);
  move(2, -2.6);

  // Then
  expect(report.mock.calls).toEqual([[]]);
  move(4, -2.5);
  move(4.15, 2.4);
  move(4.3, -2.8);
  expect(report).toHaveBeenCalledTimes(2);
});

it("ignores ordinary movement, one impact and interrupted shaking", async () => {
  // Given
  const report = jest.fn();
  await renderHook(() => useShake(true, report));

  // When
  move(1, 0.3);
  move(1.2, -0.5);
  move(1.4, 0.8);
  move(2, 3);
  move(2.02, -2.8);
  move(2.04, 2.9);
  move(3, -2.5);
  move(3.2, 2.6);
  move(5, -2.5);

  // Then
  expect(report).not.toHaveBeenCalled();
});

it("drops in-flight availability checks and samples when access changes", async () => {
  // Given
  const availability = Promise.withResolvers<boolean>();
  sensor.isAvailableAsync.mockReturnValueOnce(availability.promise);
  const report = jest.fn();
  const view = await renderHook(
    (enabled: boolean) => useShake(enabled, report),
    {
      initialProps: false,
    },
  );
  expect(sensor.isAvailableAsync).not.toHaveBeenCalled();

  // When
  await view.rerender(true);
  await view.rerender(false);
  await act(() => availability.resolve(true));

  // Then
  expect(sensor.addListener).not.toHaveBeenCalled();
  await view.rerender(true);
  move(1, 2.4);
  move(1.2, -2.6);
  await view.rerender(false);
  expect(remove).toHaveBeenCalledTimes(1);
  move(1.4, 2.8);
  expect(report).not.toHaveBeenCalled();
});

it("ignores inactive input and resumes with a fresh burst and the latest handler", async () => {
  // Given
  AppState.currentState = "background";
  const events = jest.spyOn(AppState, "addEventListener");
  const previous = jest.fn();
  const report = jest.fn();
  const view = await renderHook(
    (callback: () => void) => useShake(true, callback),
    {
      initialProps: previous,
    },
  );
  const change = events.mock.calls.find(([type]) => type === "change")![1];
  expect(sensor.addListener).not.toHaveBeenCalled();

  // When
  await act(() => change("active"));
  move(1, 2.4);
  move(1.2, -2.6);
  await act(() => change("inactive"));
  expect(remove).toHaveBeenCalledTimes(1);
  await act(() => change("active"));
  move(1.4, 2.8);
  await view.rerender(report);

  // Then
  expect(previous).not.toHaveBeenCalled();
  move(1.6, -2.6);
  move(1.8, 2.5);
  expect(report).toHaveBeenCalledTimes(1);
});

it("resumes only with fresh motion in an active focused window and stops on unmount", async () => {
  // Given
  jest.replaceProperty(Platform, "OS", "android");
  const events = jest.spyOn(AppState, "addEventListener");
  const report = jest.fn();
  const view = await renderHook(() => useShake(true, report));
  const change = events.mock.calls.find(([type]) => type === "change")![1];
  const blur = events.mock.calls.find(([type]) => type === "blur")![1];
  const focus = events.mock.calls.find(([type]) => type === "focus")![1];
  move(1, 2.4);
  move(1.2, -2.6);

  // When
  await act(() => blur());
  expect(remove).toHaveBeenCalledTimes(1);
  await act(() => change("background"));
  await act(() => focus());
  expect(sensor.addListener).toHaveBeenCalledTimes(1);
  await act(() => change("active"));
  move(1.4, 2.8);

  // Then
  expect(report).not.toHaveBeenCalled();
  move(1.6, -2.6);
  move(1.8, 2.5);
  expect(report).toHaveBeenCalledTimes(1);
  await view.unmount();
  expect(remove).toHaveBeenCalledTimes(2);
});

it("keeps the gesture unavailable if the sensor is absent or fails", async () => {
  // Given
  sensor.isAvailableAsync
    .mockResolvedValueOnce(false)
    .mockRejectedValueOnce(new Error());
  const report = jest.fn();

  // When
  const first = await renderHook(() => useShake(true, report));
  await first.unmount();
  await renderHook(() => useShake(true, report));

  // Then
  expect(sensor.addListener).not.toHaveBeenCalled();
  expect(report).not.toHaveBeenCalled();
});
