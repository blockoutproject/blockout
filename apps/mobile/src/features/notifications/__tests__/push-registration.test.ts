import AsyncStorage from "@react-native-async-storage/async-storage";
import { waitFor } from "@testing-library/react-native";
import { PermissionStatus } from "expo";
import { Platform } from "react-native";
import * as Notifications from "expo-notifications";
import { AndroidImportance } from "expo-notifications";
import type { InboxRequest } from "../api/inbox-queries";
import { createPushRegistration } from "../native/push-registration";

jest.mock("@react-native-async-storage/async-storage", () =>
  jest.requireActual(
    "@react-native-async-storage/async-storage/jest/async-storage-mock",
  ),
);
jest.mock("expo-notifications", () => ({
  getPermissionsAsync: jest.fn(),
  requestPermissionsAsync: jest.fn(),
  getDevicePushTokenAsync: jest.fn(),
  getExpoPushTokenAsync: jest.fn(),
  setNotificationChannelAsync: jest.fn().mockResolvedValue(null),
  AndroidImportance: { DEFAULT: 3 },
}));
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));
const mockFetch = jest.fn();
const env = { ...process.env };
const owner = {
  subject: "auth0|owner",
  accountId: "00000000-0000-4000-8000-000000000001",
};
const projectId = "synthetic-project";

/** Exercise one installation and the generated HTTP consumer with controlled SDK and network I/O. */
function registrationContext(request: InboxRequest = async () => ({})) {
  const push = createPushRegistration();
  const credentials = jest.fn(async () => ({ accessToken: "synthetic-token" }));
  return {
    push,
    credentials,
    register(token?: Notifications.DevicePushToken, account = owner) {
      return push.register(account, projectId, request, credentials, token);
    },
  };
}

beforeEach(async () => {
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  await AsyncStorage.clear();
  jest.mocked(Notifications.getPermissionsAsync).mockReset().mockResolvedValue({
    granted: true,
    canAskAgain: true,
    expires: "never",
    status: PermissionStatus.GRANTED,
  });
  jest
    .mocked(Notifications.getDevicePushTokenAsync)
    .mockReset()
    .mockResolvedValue({ type: "ios", data: "APNS[synthetic]" });
  jest
    .mocked(Notifications.getExpoPushTokenAsync)
    .mockReset()
    .mockResolvedValue({ type: "expo", data: "ExponentPushToken[synthetic]" });
  mockFetch
    .mockReset()
    .mockImplementation(async (url: string, init: RequestInit) => {
      if (init.method === "DELETE") {
        return new Response(null, { status: 204 });
      }
      const body = JSON.parse(String(init.body));
      return Response.json({
        id: url.split("/").at(-1),
        installationId: body.installationId,
      });
    });
});

it("clears memory even when the exact HTTP removal fails", async () => {
  // Given
  const { push, register, credentials } = registrationContext();
  await register();
  mockFetch.mockRejectedValueOnce(new Error("Removal unavailable"));

  // When
  const removal = push.remove();
  await push.remove();
  await removal;

  // Then
  expect(
    mockFetch.mock.calls.filter(([, init]) => init.method === "DELETE"),
  ).toHaveLength(1);
  expect(credentials).toHaveBeenCalledTimes(1);
});
afterEach(() => {
  process.env = { ...env };
  jest.restoreAllMocks();
  jest.useRealTimers();
});

it("keeps installation and connection through rotation, with a fresh connection after same-account sign-in", async () => {
  // Given
  const { push, register } = registrationContext();

  // When
  await register();
  jest.mocked(Notifications.getExpoPushTokenAsync).mockResolvedValueOnce({
    type: "expo",
    data: "ExponentPushToken[rotated]",
  });
  await register();
  await push.remove();
  await register();

  // Then
  const puts = mockFetch.mock.calls.filter(([, init]) => init.method === "PUT");
  expect(puts).toHaveLength(3);
  expect(puts[0][0]).toBe(puts[1][0]);
  expect(puts[2][0]).not.toBe(puts[0][0]);
  expect(puts.map(([, init]) => JSON.parse(init.body).installationId)).toEqual([
    expect.any(String),
    JSON.parse(puts[0][1].body).installationId,
    JSON.parse(puts[0][1].body).installationId,
  ]);
  expect(JSON.parse(puts[1][1].body).expoPushToken).toBe(
    "ExponentPushToken[rotated]",
  );
  expect(Notifications.getExpoPushTokenAsync).toHaveBeenCalledWith({
    projectId,
    devicePushToken: { type: "ios", data: "APNS[synthetic]" },
  });
});

it.each(["returns an older token", "fails"])(
  "uses the token event even if the outstanding native read %s",
  async (outcome) => {
    // Given
    const { register } = registrationContext();
    const native = Promise.withResolvers<Notifications.DevicePushToken>();
    const read = jest
      .mocked(Notifications.getDevicePushTokenAsync)
      .mockReturnValueOnce(native.promise);
    const pending = register();
    await waitFor(() => expect(read).toHaveBeenCalledTimes(1));

    // When
    const latest = { type: "android", data: "FCM[latest]" } as const;
    await register(latest);
    if (outcome === "fails") {
      native.reject(new Error("Native token unavailable"));
    } else {
      native.resolve({ type: "android", data: "FCM[old]" });
    }
    await pending;

    // Then
    expect(read).toHaveBeenCalledTimes(1);
    expect(Notifications.getExpoPushTokenAsync).toHaveBeenCalledTimes(1);
    expect(Notifications.getExpoPushTokenAsync).toHaveBeenCalledWith({
      projectId,
      devicePushToken: latest,
    });
    expect(mockFetch).toHaveBeenCalledTimes(1);
    expect(JSON.parse(mockFetch.mock.calls[0][1].body).expoPushToken).toBe(
      "ExponentPushToken[synthetic]",
    );
  },
);

it.each([
  { change: "rotation", data: "APNS[rotated]", account: owner },
  {
    change: "account change",
    data: "APNS[synthetic]",
    account: {
      subject: "auth0|other",
      accountId: "00000000-0000-4000-8000-000000000002",
    },
  },
])(
  "discards the old conversion after $change without clearing the new request",
  async ({ data, account }) => {
    // Given
    const { register } = registrationContext();
    const old = Promise.withResolvers<Notifications.ExpoPushToken>();
    const latest = Promise.withResolvers<Notifications.ExpoPushToken>();
    const convert = jest
      .mocked(Notifications.getExpoPushTokenAsync)
      .mockReturnValueOnce(old.promise)
      .mockReturnValueOnce(latest.promise);
    const pending = register();
    await waitFor(() => expect(convert).toHaveBeenCalledTimes(1));

    // When
    const device = { type: "ios", data } as const;
    const replacement = register(device, account);
    await waitFor(() => expect(convert).toHaveBeenCalledTimes(2));
    old.resolve({ type: "expo", data: "ExponentPushToken[obsolete]" });
    await pending;
    const repeat = register({ ...device }, account);
    latest.resolve({ type: "expo", data: "ExponentPushToken[latest]" });
    await Promise.all([replacement, repeat]);

    // Then
    expect(convert).toHaveBeenCalledTimes(2);
    expect(convert).toHaveBeenLastCalledWith({
      projectId,
      devicePushToken: device,
    });
    expect(mockFetch).toHaveBeenCalledTimes(1);
    const [url, init] = mockFetch.mock.calls[0];
    expect(url).toContain(`/accounts/${account.accountId}/`);
    expect(JSON.parse(init.body).expoPushToken).toBe(
      "ExponentPushToken[latest]",
    );
  },
);

it("shares an outstanding acquisition and releases it after conversion fails", async () => {
  // Given
  const { register } = registrationContext();
  const convert = jest
    .mocked(Notifications.getExpoPushTokenAsync)
    .mockRejectedValueOnce(new Error("Offline"));

  // When
  await Promise.all([register(), register()]);
  expect(Notifications.getPermissionsAsync).toHaveBeenCalledTimes(1);
  expect(convert).toHaveBeenCalledTimes(1);
  expect(mockFetch).not.toHaveBeenCalled();
  await register();

  // Then
  expect(convert).toHaveBeenCalledTimes(2);
  expect(mockFetch).toHaveBeenCalledTimes(1);
});

it("discards token acquisition after its connection is removed", async () => {
  // Given
  const { push, register, credentials } = registrationContext();
  const token = Promise.withResolvers<Notifications.ExpoPushToken>();
  jest
    .mocked(Notifications.getExpoPushTokenAsync)
    .mockReturnValueOnce(token.promise);
  const pending = register();
  await waitFor(() =>
    expect(Notifications.getExpoPushTokenAsync).toHaveBeenCalledTimes(1),
  );

  // When
  await push.remove();
  token.resolve({ type: "expo", data: "ExponentPushToken[obsolete]" });
  await pending;

  // Then
  expect(credentials).not.toHaveBeenCalled();
  expect(mockFetch).not.toHaveBeenCalled();
});

it("leaves without push credentials or requests after first permission denial", async () => {
  // Given
  const { push, register, credentials } = registrationContext();
  jest.mocked(Notifications.getPermissionsAsync).mockResolvedValue({
    granted: false,
    canAskAgain: true,
    expires: "never",
    status: PermissionStatus.UNDETERMINED,
  });
  jest.mocked(Notifications.requestPermissionsAsync).mockResolvedValueOnce({
    granted: false,
    canAskAgain: false,
    expires: "never",
    status: PermissionStatus.DENIED,
  });

  // When
  await register();
  await push.remove();

  // Then
  expect(Notifications.requestPermissionsAsync).toHaveBeenCalledTimes(1);
  expect(Notifications.getDevicePushTokenAsync).not.toHaveBeenCalled();
  expect(Notifications.getExpoPushTokenAsync).not.toHaveBeenCalled();
  expect(credentials).not.toHaveBeenCalled();
  expect(mockFetch).not.toHaveBeenCalled();
});

it("leaves without push credentials or requests when admission cancels before dispatch", async () => {
  // Given
  const admission = new AbortController();
  admission.abort();
  const { push, register, credentials } = registrationContext(async () => ({
    signal: admission.signal,
  }));

  // When
  await register();
  await push.remove();

  // Then
  expect(credentials).not.toHaveBeenCalled();
  expect(mockFetch).not.toHaveBeenCalled();
});

it("creates Android's channel before requesting an Expo address", async () => {
  // Given
  jest.replaceProperty(Platform, "OS", "android");
  const { register } = registrationContext();

  // When
  await register();

  // Then
  expect(Notifications.setNotificationChannelAsync).toHaveBeenCalledWith(
    "default",
    {
      name: "Notifications",
      importance: AndroidImportance.DEFAULT,
    },
  );
  expect(
    mockFetch.mock.calls.filter(([, init]) => init.method === "PUT"),
  ).toHaveLength(1);
});

it("bounds the whole removal even when credential retrieval never completes", async () => {
  // Given
  jest.useFakeTimers();
  const { push, register, credentials } = registrationContext();
  credentials.mockImplementation(() => new Promise(() => undefined));
  await register();

  // When
  const completed = jest.fn();
  const pending = push.remove().then(completed);
  await jest.advanceTimersByTimeAsync(3_000);
  await pending;
  await push.remove();

  // Then
  expect(completed).toHaveBeenCalledTimes(1);
  expect(
    mockFetch.mock.calls.filter(([, init]) => init.method === "DELETE"),
  ).toHaveLength(0);
  expect(credentials).toHaveBeenCalledTimes(1);
});

it("cancels controllable PUT but preserves the explicit already-transmitted limit", async () => {
  // Given
  const { push, register } = registrationContext();
  const response = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(response.promise);
  const pending = register();
  await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));
  const [url, init] = mockFetch.mock.calls[0];

  // When
  const removal = push.remove();
  const abortedBeforeWaiting = init.signal.aborted;
  await removal;
  response.resolve(
    Response.json({
      id: url.split("/").at(-1),
      installationId: JSON.parse(init.body).installationId,
    }),
  );
  await pending;

  // Then
  expect(abortedBeforeWaiting).toBe(true);
  expect(
    mockFetch.mock.calls.filter(([, value]) => value.method === "DELETE"),
  ).toHaveLength(1);
  expect(mockFetch.mock.calls[1][0]).toBe(url);
});

it("attempts one exact removal after a registration response is lost", async () => {
  // Given
  const { push, register, credentials } = registrationContext();
  mockFetch.mockRejectedValueOnce(new Error("Registration response lost"));
  await register();

  // When
  await push.remove();
  await push.remove();

  // Then
  const [url] = mockFetch.mock.calls[0];
  expect(
    mockFetch.mock.calls.map(([destination, init]) => [
      destination,
      init.method,
    ]),
  ).toEqual([
    [url, "PUT"],
    [url, "DELETE"],
  ]);
  expect(credentials).toHaveBeenCalledTimes(1);
});

it("abandons in-flight push work for the erased account locally", async () => {
  // Given
  const { push, register, credentials } = registrationContext();
  const response = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(response.promise);
  const pending = register();
  await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));
  const [, init] = mockFetch.mock.calls[0];

  // When
  push.abandon("00000000-0000-4000-8000-000000000002");
  const abortedAfterOtherAccount = init.signal.aborted;
  push.abandon(owner.accountId);
  response.reject(new Error("Registration response lost"));
  await pending;
  await push.remove();

  // Then
  expect(abortedAfterOtherAccount).toBe(false);
  expect(init.signal.aborted).toBe(true);
  expect(credentials).not.toHaveBeenCalled();
  expect(mockFetch.mock.calls.map(([, request]) => request.method)).toEqual([
    "PUT",
  ]);
});
