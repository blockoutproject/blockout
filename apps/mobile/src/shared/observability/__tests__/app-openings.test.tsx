import { act, cleanup, renderHook } from "@testing-library/react-native";
import { AppState, type AppStateStatus } from "react-native";
import { useAppOpenings } from "../app-openings";

const mockFetch = jest.fn<
  Promise<Response>,
  [RequestInfo | URL, RequestInit?]
>();
jest.mock("expo/fetch", () => ({
  fetch: (url: RequestInfo | URL, options?: RequestInit) =>
    mockFetch(url, options),
}));

const originalApiUrl = process.env.EXPO_PUBLIC_API_URL;
const originalAppState = AppState.currentState;

beforeEach(() => {
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  mockFetch.mockReset().mockResolvedValue(new Response(null, { status: 204 }));
});

afterEach(async () => {
  await cleanup();
  jest.restoreAllMocks();
  AppState.currentState = originalAppState;
  if (originalApiUrl === undefined) {
    delete process.env.EXPO_PUBLIC_API_URL;
  } else {
    process.env.EXPO_PUBLIC_API_URL = originalApiUrl;
  }
});

/** Delivers actual lifecycle sequences without involving the app's unrelated providers. */
function nativeAppState(initial: AppStateStatus | null) {
  AppState.currentState = initial;
  const listeners = new Set<(state: AppStateStatus) => void>();
  jest.spyOn(AppState, "addEventListener").mockImplementation((_, listener) => {
    listeners.add(listener);
    return { remove: () => listeners.delete(listener) };
  });

  return async (...states: AppStateStatus[]) => {
    await act(async () => {
      for (const state of states) {
        AppState.currentState = state;
        listeners.forEach((listener) => listener(state));
      }
    });
  };
}

it("reports one anonymous opening when the app launches active", async () => {
  // Given
  const transition = nativeAppState("active");

  // When
  const view = await renderHook(useAppOpenings);
  await view.rerender(undefined);
  await transition("active");

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(1);
  const [url, request] = mockFetch.mock.calls[0];
  expect(String(url)).toBe("https://api.example.invalid/application-openings");
  expect(request?.method).toBe("POST");
  expect(request?.body).toBeUndefined();
  expect(new Headers(request?.headers).get("Authorization")).toBeNull();
});

it("waits for the first active state and reports each actual background return once", async () => {
  // Given
  const transition = nativeAppState(null);
  const view = await renderHook(useAppOpenings);
  expect(mockFetch).not.toHaveBeenCalled();

  // When
  await transition("inactive", "active", "inactive", "active");

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(1);

  // When
  await transition("background", "inactive", "active", "active");

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(2);

  // When
  await view.unmount();
  await transition("background", "active");

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(2);
});

it("leaves a failed transmission alone and reports the next opening", async () => {
  // Given
  const transition = nativeAppState("active");
  mockFetch.mockRejectedValueOnce(new Error("Offline"));

  // When
  await renderHook(useAppOpenings);
  await transition("active");

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(1);

  // When
  await transition("background", "active");

  // Then
  expect(mockFetch).toHaveBeenCalledTimes(2);
});
