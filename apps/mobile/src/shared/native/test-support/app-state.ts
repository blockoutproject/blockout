import { act } from "@testing-library/react-native";
import { AppState, type AppStateStatus } from "react-native";

export function trackAppState() {
  const listeners = new Set<(state: AppStateStatus) => void>();
  jest
    .spyOn(AppState, "addEventListener")
    .mockImplementation((event, listener) => {
      if (event === "change") {
        listeners.add(listener);
      }
      return { remove: () => listeners.delete(listener) };
    });
  return async (state: AppStateStatus) => {
    await act(async () => {
      AppState.currentState = state;
      listeners.forEach((listener) => listener(state));
    });
  };
}
