import { act, cleanup, renderHook } from "@testing-library/react-native";
import { Accelerometer, type AccelerometerMeasurement } from "expo-sensors";
import { trackAppState } from "@/shared/native/test-support/app-state";
import { AppState, Platform } from "react-native";
import { useReportShake } from "../use-report-shake";

const originalState = AppState.currentState;
let changeState: ReturnType<typeof trackAppState>;
const sensors = new Set<(sample: AccelerometerMeasurement) => void>();

beforeEach(() => {
  AppState.currentState = "active";
  changeState = trackAppState();
  jest.spyOn(Accelerometer, "isAvailableAsync").mockResolvedValue(true);
  jest.spyOn(Accelerometer, "setUpdateInterval").mockImplementation(() => {});
  jest.spyOn(Accelerometer, "addListener").mockImplementation((listener) => {
    sensors.add(listener);
    return { remove: () => sensors.delete(listener) };
  });
});

afterEach(async () => {
  await cleanup();
  jest.restoreAllMocks();
  AppState.currentState = originalState;
  sensors.clear();
});

function sample(timestamp: number, x: number) {
  sensors.forEach((listener) => listener({ timestamp, x, y: 0, z: 1 }));
}

it("offers one report per deliberate shake to the current screen", async () => {
  // Given
  const first = jest.fn();
  const current = jest.fn();
  const view = await renderHook(
    (report: () => void) => useReportShake(true, report),
    { initialProps: first },
  );
  await view.rerender(current);

  // When
  sample(1, 3);
  sample(1.12, -3);
  sample(1.24, 3);
  sample(1.36, -3);
  sample(1.48, 3);
  sample(1.6, -3);

  // Then
  expect(sensors.size).toBe(1);
  expect(first).not.toHaveBeenCalled();
  expect(current).toHaveBeenCalledTimes(1);
  expect(current).toHaveBeenCalledWith();

  // When
  sample(3, -3);
  sample(3.2, 0);
  sample(3.4, 3);
  sample(3.6, -3);

  // Then
  expect(current).toHaveBeenCalledTimes(2);
});

it("ignores ordinary motion, a single impact and separated peaks", async () => {
  // Given
  const report = jest.fn();
  await renderHook(() => useReportShake(true, report));

  // When
  sample(1, 0.5);
  sample(1.1, -0.5);
  sample(1.2, 0.5);
  sample(2, 4);
  sample(2.04, 3);
  sample(2.08, 3);
  sample(3, -3);
  sample(4, 3);

  // Then
  expect(report).not.toHaveBeenCalled();
});

it("discards motion on backgrounding, access loss and unmount", async () => {
  // Given
  const report = jest.fn();
  AppState.currentState = "background";
  const view = await renderHook(
    (enabled: boolean) => useReportShake(enabled, report),
    { initialProps: true },
  );
  expect(sensors.size).toBe(0);

  // When
  await changeState("active");
  sample(1, 3);
  sample(1.1, -3);
  await changeState("inactive");

  // Then
  expect(sensors.size).toBe(0);

  // When
  await changeState("background");
  await changeState("active");
  sample(1.2, 3);
  sample(1.3, -3);
  await view.rerender(false);

  // Then
  expect(sensors.size).toBe(0);
  expect(report).not.toHaveBeenCalled();

  // When
  await view.rerender(true);
  sample(1.4, 3);
  sample(1.5, -3);

  // Then
  expect(report).not.toHaveBeenCalled();

  // When
  sample(1.6, 3);
  await view.unmount();

  // Then
  expect(report).toHaveBeenCalledTimes(1);
  expect(sensors.size).toBe(0);
  await changeState("active");
  expect(sensors.size).toBe(0);
});

it("discards interrupted motion while another Android window has focus", async () => {
  // Given
  jest.replaceProperty(Platform, "OS", "android");
  const report = jest.fn();
  await renderHook(() => useReportShake(true, report));
  const events = jest.mocked(AppState.addEventListener).mock.calls;
  const blur = events.find(([name]) => name === "blur")?.[1];
  const focus = events.find(([name]) => name === "focus")?.[1];
  sample(1, 3);
  sample(1.1, -3);

  // When
  await act(async () => blur?.("active"));

  // Then
  expect(sensors.size).toBe(0);
  await act(async () => focus?.("active"));
  sample(1.2, 3);
  expect(report).not.toHaveBeenCalled();
  expect(sensors.size).toBe(1);
});

it("skips unavailable hardware without asking for permission", async () => {
  // Given
  jest.mocked(Accelerometer.isAvailableAsync).mockResolvedValue(false);
  const request = jest.spyOn(Accelerometer, "requestPermissionsAsync");

  // When
  await renderHook(() => useReportShake(true, jest.fn()));

  // Then
  expect(sensors.size).toBe(0);
  expect(request).not.toHaveBeenCalled();
});

it("ignores late sensor availability after backgrounding", async () => {
  // Given
  const availability = Promise.withResolvers<boolean>();
  jest
    .mocked(Accelerometer.isAvailableAsync)
    .mockReturnValue(availability.promise);
  await renderHook(() => useReportShake(true, jest.fn()));

  // When
  await changeState("background");
  await act(async () => availability.resolve(true));

  // Then
  expect(sensors.size).toBe(0);
});
