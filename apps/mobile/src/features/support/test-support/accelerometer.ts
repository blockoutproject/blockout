import { act } from "@testing-library/react-native";
import { Accelerometer, type AccelerometerMeasurement } from "expo-sensors";
import { Alert, AppState } from "react-native";

/** Delivers samples only to the Expo listeners the app currently owns. */
export function trackAccelerometer() {
  const sensors = new Set<(sample: AccelerometerMeasurement) => void>();
  jest.spyOn(Accelerometer, "isAvailableAsync").mockResolvedValue(true);
  jest.spyOn(Accelerometer, "setUpdateInterval").mockImplementation(() => {});
  jest.spyOn(Accelerometer, "addListener").mockImplementation((listener) => {
    sensors.add(listener);
    return { remove: () => sensors.delete(listener) };
  });

  function sample(timestamp: number, x: number) {
    sensors.forEach((listener) => listener({ timestamp, x, y: 0, z: 1 }));
  }

  return { sensors, sample };
}

/** Exercises the real shake detection and report prompt on an active route. */
export function observeMotion() {
  AppState.currentState = "active";
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const { sample } = trackAccelerometer();
  let time = 0;
  return () =>
    act(() => {
      time += 2;
      [3, -3, 3].forEach((x, i) => sample(time + i * 0.12, x));
    });
}
