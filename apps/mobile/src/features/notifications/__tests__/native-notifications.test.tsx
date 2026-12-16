import {
  act,
  cleanup,
  render,
  screen,
  waitFor,
} from "@testing-library/react-native";
import { QueryClientProvider, useQueryClient } from "@tanstack/react-query";
import { useLayoutEffect } from "react";
import * as Notifications from "expo-notifications";
import { PermissionStatus } from "expo";
import { AccessibilityInfo, AppState } from "react-native";
import { getGetMyAccountQueryKey } from "../../../../.generated/mobile";
import {
  AccessAdmissionProvider,
  useAccessAdmission,
} from "@/features/access/queries/use-access-admission";
import { NotificationLifecycle } from "../native/notification-lifecycle";
import { createPushRegistration } from "../native/push-registration";
import { createInboxQueries } from "../api/inbox-queries";
import { NotificationState } from "../state/notification-state";
import {
  AccountSessionProvider,
  useAccountSession,
  type AccountSession,
} from "@/features/accounts/session/account-session-provider";
import {
  credentialsFor,
  mockAuth0,
} from "@/features/accounts/test-support/native-auth0";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import { accountResponse } from "@/features/accounts/test-support/account-response";
import { createQueryClient } from "@/shared/query/query-client";
import { notificationResponse } from "../test-support/notification-data";
import { nativeNotificationResponse } from "../test-support/native-notification-data";
import { AccountFeedbackProvider } from "@/features/accounts/test-support/account-feedback-provider";
import { ThemeProvider } from "@/shared/theme/theme-provider";

jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
jest.mock("@react-native-async-storage/async-storage", () =>
  jest.requireActual(
    "@react-native-async-storage/async-storage/jest/async-storage-mock",
  ),
);
jest.mock("@/features/onboarding/initialize-v2-installation", () => ({
  initializeV2Installation: jest.fn(),
}));
jest.mock("react-native-purchases", () => ({
  __esModule: true,
  default: jest.requireActual("@/features/pro/test-support/native-purchases")
    .mockPurchases,
}));
jest.mock("react-native-auth0", () => {
  jest.requireActual("react-native").NativeModules.A0Auth0 = jest.requireActual(
    "@/features/accounts/test-support/native-auth0",
  ).mockAuth0;
  return jest.requireActual("react-native-auth0");
});
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));
jest.mock("expo-router", () => ({
  ...jest.requireActual("expo-router"),
  useRootNavigationState: () => ({ key: "root" }),
  useSegments: () => ["(ordinary)"],
  useRouter: () => ({ push: mockOpen }),
}));
jest.mock("expo-constants", () => ({
  __esModule: true,
  default: { easConfig: { projectId: "synthetic-project" } },
}));
jest.mock("expo-notifications", () => ({
  DEFAULT_ACTION_IDENTIFIER: "default",
  setNotificationHandler: jest.fn(),
  getPermissionsAsync: jest.fn(),
  getDevicePushTokenAsync: jest.fn(),
  getExpoPushTokenAsync: jest.fn(),
  addPushTokenListener: jest.fn(() => ({ remove: jest.fn() })),
  addNotificationReceivedListener: jest.fn(() => ({ remove: jest.fn() })),
  addNotificationResponseReceivedListener: jest.fn(() => ({
    remove: jest.fn(),
  })),
  getLastNotificationResponse: jest.fn(),
  clearLastNotificationResponse: jest.fn(),
  setBadgeCountAsync: jest.fn().mockResolvedValue(true),
  getPresentedNotificationsAsync: jest.fn(),
  dismissAllNotificationsAsync: jest.fn(),
}));
const mockFetch = jest.fn();
const mockOpen = jest.fn();
const devicePushToken = { type: "ios", data: "APNS[synthetic]" } as const;
const expoPushToken = {
  type: "expo",
  data: "ExponentPushToken[synthetic]",
} as const;
// Capture process setup before F14 initialization can delay rendering of the lifecycle component.
const foregroundHandler = jest.mocked(Notifications.setNotificationHandler).mock
  .calls[0]?.[0];
const env = { ...process.env };
const row = notificationResponse();
const ownerId = "00000000-0000-4000-8000-000000000001";
let client = createQueryClient();
let privateClient: ReturnType<typeof createQueryClient>;
let session: AccountSession;
let push = createPushRegistration();

/** Real session, Query transport, inbox consumers; native events and navigation are boundary doubles. */
function Capture({
  deferRegistration,
}: Readonly<{ deferRegistration?: boolean }>) {
  const current = useAccountSession();
  const access = useAccessAdmission();
  const cache = useQueryClient();
  useLayoutEffect(() => {
    privateClient = cache;
  }, [cache]);
  useLayoutEffect(() => {
    session = current;
  });
  return (
    <AccountFeedbackProvider>
      <NotificationState>
        <NotificationLifecycle
          registration={push}
          enabled={access.ordinary}
          deferRegistration={deferRegistration}
        />
      </NotificationState>
    </AccountFeedbackProvider>
  );
}

/** Mirrors the existing root theme/feedback/session ownership with controlled SDK/network boundaries. */
function Root({
  deferRegistration,
}: Readonly<{ deferRegistration?: boolean }>) {
  return (
    <ThemeProvider>
      <QueryClientProvider client={client}>
        <ApplicationAccessProvider>
          <AccountSessionProvider removePushRegistration={push.remove}>
            <AccessAdmissionProvider>
              <Capture deferRegistration={deferRegistration} />
            </AccessAdmissionProvider>
          </AccountSessionProvider>
        </ApplicationAccessProvider>
      </QueryClientProvider>
    </ThemeProvider>
  );
}

function registrationPuts() {
  return mockFetch.mock.calls.filter(([, init]) => init.method === "PUT");
}

async function startRegistration() {
  jest.mocked(Notifications.getPermissionsAsync).mockResolvedValue({
    granted: true,
    canAskAgain: true,
    status: PermissionStatus.GRANTED,
    expires: "never",
  });
  await render(<Root />);
  await waitFor(() =>
    expect(Notifications.getExpoPushTokenAsync).toHaveBeenCalledTimes(1),
  );
  const listener = jest
    .mocked(Notifications.addPushTokenListener)
    .mock.calls.at(-1)?.[0];
  if (!listener) {
    throw new Error("Token listener must be registered");
  }
  return listener;
}

beforeEach(() => {
  jest.mocked(Notifications.addPushTokenListener).mockClear();
  jest.useFakeTimers({ now: new Date("2026-10-28T12:00:00Z") });
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_DOMAIN = "identity.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID = "synthetic-mobile";
  client = createQueryClient();
  push = createPushRegistration();
  jest.mocked(initializeV2Installation).mockResolvedValue(undefined);
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(true);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("synthetic-owner"));
  mockAuth0.clearCredentials.mockReset().mockResolvedValue();
  mockAuth0.webAuthLogout.mockReset().mockResolvedValue();
  jest
    .mocked(Notifications.getLastNotificationResponse)
    .mockReset()
    .mockReturnValue(null);
  jest.mocked(Notifications.clearLastNotificationResponse).mockClear();
  jest
    .mocked(Notifications.addNotificationResponseReceivedListener)
    .mockClear();
  jest.mocked(Notifications.addNotificationReceivedListener).mockClear();
  mockOpen.mockReset();
  jest
    .mocked(Notifications.setBadgeCountAsync)
    .mockReset()
    .mockResolvedValue(true);
  jest.mocked(Notifications.getPermissionsAsync).mockReset().mockResolvedValue({
    granted: false,
    canAskAgain: false,
    status: PermissionStatus.DENIED,
    expires: "never",
  });
  jest
    .mocked(Notifications.getDevicePushTokenAsync)
    .mockReset()
    .mockResolvedValue(devicePushToken);
  jest
    .mocked(Notifications.getExpoPushTokenAsync)
    .mockReset()
    .mockResolvedValue(expoPushToken);
  mockFetch
    .mockReset()
    .mockImplementation(async (url: string, init: RequestInit) => {
      if (url.endsWith("application-access")) {
        return Response.json(applicationAccessResponse());
      }
      if (url.endsWith("accounts/me")) {
        return Response.json(accountResponse({ accountId: ownerId }));
      }
      if (url.endsWith("/notifications")) {
        return Response.json({ notifications: [row] });
      }
      if (init.method === "PUT" && url.includes("push-subscriptions")) {
        return Response.json({
          id: url.split("/").at(-1),
          installationId: JSON.parse(String(init.body)).installationId,
        });
      }
      if (url.endsWith(`/notifications/${row.id}`) && init.method === "PATCH") {
        return Response.json({ ...row, read: true });
      }
      throw new Error("Unexpected synthetic boundary");
    });
});

it("handles notification taps while an announcement defers permission requests", async () => {
  // Given the app has ordinary access and a pending announcement.
  await render(<Root deferRegistration />);
  await waitFor(() => expect(session.accountId).toBe(ownerId));

  // When the user follows a notification before the prompt can open.
  await act(tapOwnerNotification);

  // Then navigation proceeds without requesting permission.
  expect(mockOpen).toHaveBeenCalledWith({
    pathname: "/matches/[matchId]",
    params: { matchId: row.match.id },
  });
  expect(Notifications.getPermissionsAsync).not.toHaveBeenCalled();

  // When the announcement releases its place.
  await screen.rerender(<Root />);

  // Then registration can check permission once.
  await waitFor(() =>
    expect(Notifications.getPermissionsAsync).toHaveBeenCalledTimes(1),
  );
});

it("keeps the existing push registration through later announcements", async () => {
  // Given
  await startRegistration();
  await waitFor(() => expect(registrationPuts()).toHaveLength(1));

  // When a subsequent check presents an announcement.
  await screen.rerender(<Root deferRegistration />);
  await screen.rerender(<Root />);

  // Then dismissal is not a new registration opportunity.
  expect(Notifications.getPermissionsAsync).toHaveBeenCalledTimes(1);
  expect(registrationPuts()).toHaveLength(1);
});

it("uses a native token change only to reacquire the Expo address for the same connection", async () => {
  // Given
  const changed = await startRegistration();
  await waitFor(() => expect(registrationPuts()).toHaveLength(1));

  // When
  const rotated = { type: "ios", data: "APNS[rotated]" } as const;
  await act(async () => changed(rotated));

  // Then
  await waitFor(() => expect(registrationPuts()).toHaveLength(2));
  expect(Notifications.getDevicePushTokenAsync).toHaveBeenCalledTimes(1);
  expect(Notifications.getExpoPushTokenAsync).toHaveBeenLastCalledWith({
    projectId: "synthetic-project",
    devicePushToken: rotated,
  });
  const [first, second] = registrationPuts();
  expect(second[0]).toBe(first[0]);
  expect(JSON.parse(second[1].body).expoPushToken).toBe(expoPushToken.data);
});
afterEach(async () => {
  expect(
    mockFetch.mock.calls.some(([url]) =>
      String(url).endsWith("/notification-summary"),
    ),
  ).toBe(false);
  await cleanup();
  await privateClient?.cancelQueries();
  client.clear();
  privateClient?.clear();
  await jest.runOnlyPendingTimersAsync();
  jest.useRealTimers();
  process.env = { ...env };
  jest.restoreAllMocks();
});

it("clears a previous badge nonblockingly and keeps an unopened inbox silent on receipt", async () => {
  // Given
  jest
    .mocked(Notifications.setBadgeCountAsync)
    .mockRejectedValueOnce(new Error("Native badge unavailable"));
  await render(<Root />);
  await waitFor(() => expect(session.accountId).toBe(ownerId));
  const handler = foregroundHandler;
  const receive = jest
    .mocked(Notifications.addNotificationReceivedListener)
    .mock.calls.at(-1)?.[0];
  if (!handler || !receive) {
    throw new Error("SDK listeners must be registered");
  }
  const before = mockFetch.mock.calls.length;

  // When
  const behavior = await handler.handleNotification(
    nativeNotificationResponse("system-response", Date.now(), {
      ownerAccountId: ownerId,
      notificationId: row.id,
      matchId: row.match.id,
    }).notification,
  );
  await act(async () =>
    receive(
      nativeNotificationResponse("system-response", Date.now(), {
        ownerAccountId: ownerId,
        notificationId: row.id,
        matchId: row.match.id,
      }).notification,
    ),
  );

  // Then
  expect(behavior).toEqual({
    shouldShowBanner: false,
    shouldShowList: false,
    shouldPlaySound: false,
    shouldSetBadge: false,
  });
  expect(mockFetch.mock.calls).toHaveLength(before);
  expect(Notifications.setBadgeCountAsync).toHaveBeenCalledWith(0);
  expect(
    jest
      .mocked(Notifications.setBadgeCountAsync)
      .mock.calls.every(([count]) => count === 0),
  ).toBe(true);
  expect(mockOpen).not.toHaveBeenCalled();
  expect(Notifications.getPresentedNotificationsAsync).not.toHaveBeenCalled();
  expect(Notifications.dismissAllNotificationsAsync).not.toHaveBeenCalled();
});

it("opens a cold Match tap before account resolution without a premature or deferred acknowledgment", async () => {
  // Given: identity and public admission resolve while the first account response remains outstanding.
  const accountRead = Promise.withResolvers<Response>();
  const ordinary = mockFetch.getMockImplementation();
  if (!ordinary) {
    throw new Error("Synthetic HTTP boundary is required");
  }
  mockFetch.mockImplementation((url: string, init: RequestInit) =>
    url.endsWith("accounts/me") ? accountRead.promise : ordinary(url, init),
  );
  jest.mocked(Notifications.getLastNotificationResponse).mockReturnValue(
    nativeNotificationResponse("before-account", Date.now(), {
      ownerAccountId: ownerId,
      notificationId: row.id,
      matchId: row.match.id,
    }),
  );

  try {
    // When
    await render(<Root />);

    // Then: navigation consumes the response independently from private account availability.
    await waitFor(() =>
      expect(mockOpen).toHaveBeenCalledWith({
        pathname: "/matches/[matchId]",
        params: { matchId: row.match.id },
      }),
    );
    expect(session.subject).toBe("synthetic-owner");
    expect(session.accountId).toBeNull();
    expect(Notifications.clearLastNotificationResponse).toHaveBeenCalledTimes(
      1,
    );
    expect(
      mockFetch.mock.calls.some(([, init]) => init.method === "PATCH"),
    ).toBe(false);

    // When
    await act(() =>
      accountRead.resolve(
        Response.json(accountResponse({ accountId: ownerId })),
      ),
    );
    await waitFor(() => expect(session.accountId).toBe(ownerId));

    // Then: later matching data does not replay the already consumed tap.
    expect(mockOpen).toHaveBeenCalledTimes(1);
    expect(
      mockFetch.mock.calls.some(([, init]) => init.method === "PATCH"),
    ).toBe(false);
    expect(Notifications.clearLastNotificationResponse).toHaveBeenCalledTimes(
      1,
    );
  } finally {
    await act(() =>
      accountRead.resolve(
        Response.json(accountResponse({ accountId: ownerId })),
      ),
    );
  }
});

it("handles a matching-owner tap and its duplicate once, clears it, and reads even if navigation fails", async () => {
  // Given
  mockOpen.mockImplementation(() => {
    throw new Error("Navigation unavailable");
  });
  await render(<Root />);
  await waitFor(() => expect(session.accountId).toBe(ownerId));
  const tap = jest
    .mocked(Notifications.addNotificationResponseReceivedListener)
    .mock.calls.at(-1)?.[0];
  if (!tap) {
    throw new Error("Tap listener must be registered");
  }

  // When
  const response = nativeNotificationResponse("system-response", Date.now(), {
    ownerAccountId: ownerId,
    notificationId: row.id,
    matchId: row.match.id,
  });
  await act(async () => {
    tap(response);
    tap(response);
  });

  // Then
  await waitFor(() =>
    expect(
      mockFetch.mock.calls.filter(([, init]) => init.method === "PATCH"),
    ).toHaveLength(1),
  );
  expect(mockOpen).toHaveBeenCalledTimes(1);
  expect(mockOpen).toHaveBeenCalledWith({
    pathname: "/matches/[matchId]",
    params: { matchId: row.match.id },
  });
  expect(Notifications.clearLastNotificationResponse).toHaveBeenCalledTimes(1);
  expect(await screen.findByRole("alert")).toBeOnTheScreen();
});

function tapOwnerNotification() {
  const tap = jest
    .mocked(Notifications.addNotificationResponseReceivedListener)
    .mock.calls.at(-1)?.[0];
  if (!tap) {
    throw new Error("Tap listener must be registered");
  }
  tap(
    nativeNotificationResponse("system-response", Date.now(), {
      ownerAccountId: ownerId,
      notificationId: row.id,
      matchId: row.match.id,
    }),
  );
}

it("reports one native tap failure when navigation and marking the same notification fail separately", async () => {
  // Given
  const reading = Promise.withResolvers<Response>();
  const announce = jest.spyOn(AccessibilityInfo, "announceForAccessibility");
  const peer = mockFetch.getMockImplementation();
  mockFetch.mockImplementation((url: string, init: RequestInit) => {
    if (init.method === "PATCH") {
      return reading.promise;
    }
    if (!peer) {
      throw new Error("Missing HTTP boundary");
    }
    return peer(url, init);
  });
  mockOpen.mockImplementation(() => {
    throw new Error("Native navigation unavailable");
  });
  await render(<Root />);
  await waitFor(() => expect(session.accountId).toBe(ownerId));

  // When
  await act(tapOwnerNotification);
  await waitFor(() => expect(announce).toHaveBeenCalledTimes(1));

  // Then
  expect(mockOpen).toHaveBeenCalledTimes(1);
  expect(
    mockFetch.mock.calls.filter(([, init]) => init.method === "PATCH"),
  ).toHaveLength(1);

  // When
  await act(async () =>
    reading.reject(new TypeError("Read acknowledgement unavailable")),
  );
  await waitFor(() => expect(privateClient.isMutating()).toBe(0));

  // Then
  expect(announce).toHaveBeenCalledTimes(1);
  expect(
    mockFetch.mock.calls.filter(([, init]) => init.method === "PATCH"),
  ).toHaveLength(1);
  expect(Notifications.clearLastNotificationResponse).toHaveBeenCalledTimes(1);
});

it("keeps a late push read failure out of a replacement account under the same subject", async () => {
  // Given
  await render(<Root />);
  await waitFor(() => expect(session.accountId).toBe(ownerId));
  const reading = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(reading.promise);
  await act(tapOwnerNotification);
  await waitFor(() =>
    expect(mockFetch).toHaveBeenCalledWith(
      expect.stringContaining(`/accounts/${ownerId}/notifications/${row.id}`),
      expect.objectContaining({ method: "PATCH" }),
    ),
  );

  // When
  const replacement = "00000000-0000-4000-8000-000000000002";
  mockFetch.mockResolvedValueOnce(
    Response.json(accountResponse({ accountId: replacement })),
  );
  await act(() =>
    privateClient.refetchQueries({
      queryKey: getGetMyAccountQueryKey(),
      exact: true,
    }),
  );
  await waitFor(() => expect(session.accountId).toBe(replacement));
  await act(() =>
    reading.reject(new TypeError("Read acknowledgement unavailable")),
  );
  await waitFor(() => expect(privateClient.isMutating()).toBe(0));

  // Then
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  expect(mockOpen).toHaveBeenCalledTimes(1);
});

it("installs foreground silence before asynchronous installation initialization finishes", async () => {
  // Given
  const initialized = Promise.withResolvers<void>();
  jest.mocked(initializeV2Installation).mockReturnValue(initialized.promise);

  // When
  await render(<Root />);

  // Then
  expect(foregroundHandler).toBeDefined();
  expect(
    await foregroundHandler?.handleNotification(
      nativeNotificationResponse("system-response", Date.now(), {
        ownerAccountId: ownerId,
        notificationId: row.id,
        matchId: row.match.id,
      }).notification,
    ),
  ).toEqual({
    shouldShowBanner: false,
    shouldShowList: false,
    shouldPlaySound: false,
    shouldSetBadge: false,
  });
  await act(async () => initialized.resolve());
});

it("reports a failed read action without cancelling its successful match navigation", async () => {
  // Given
  const ordinary = mockFetch.getMockImplementation();
  if (!ordinary) {
    throw new Error("Synthetic HTTP boundary is required");
  }
  mockFetch.mockImplementation((url: string, init: RequestInit) =>
    url.includes(`/notifications/${row.id}`)
      ? Promise.resolve(new Response(null, { status: 503 }))
      : ordinary(url, init),
  );
  await render(<Root />);
  await waitFor(() => expect(session.accountId).toBe(ownerId));

  // When
  await act(tapOwnerNotification);

  // Then
  expect(await screen.findByRole("alert")).toBeOnTheScreen();
  expect(mockOpen).toHaveBeenCalledTimes(1);
  expect(
    mockFetch.mock.calls.filter(([, init]) => init.method === "PATCH"),
  ).toHaveLength(1);
});

it("keeps a failed passive receive refresh discreet", async () => {
  // Given
  await render(<Root />);
  await waitFor(() => expect(session.accountId).toBe(ownerId));
  const receive = jest
    .mocked(Notifications.addNotificationReceivedListener)
    .mock.calls.at(-1)?.[0];
  if (!receive) {
    throw new Error("Receive listener must be registered");
  }
  const ordinary = mockFetch.getMockImplementation();
  if (!ordinary) {
    throw new Error("Synthetic HTTP boundary is required");
  }
  const queries = createInboxQueries(
    { subject: session.subject, accountId: ownerId },
    async () => ({}),
  );
  await privateClient.fetchInfiniteQuery(queries.inbox);
  const before = mockFetch.mock.calls.filter(([url]) =>
    url.endsWith("/notifications"),
  ).length;
  mockFetch.mockImplementation((url: string, init: RequestInit) =>
    url.endsWith("/notifications")
      ? Promise.resolve(new Response(null, { status: 503 }))
      : ordinary(url, init),
  );

  // When
  await act(async () =>
    receive(
      nativeNotificationResponse("system-response", Date.now(), {
        ownerAccountId: ownerId,
        notificationId: row.id,
        matchId: row.match.id,
      }).notification,
    ),
  );

  // Then
  await waitFor(() =>
    expect(
      mockFetch.mock.calls.filter(([url]) => url.endsWith("/notifications"))
        .length,
    ).toBeGreaterThan(before),
  );
  expect(screen.queryByRole("alert")).toBeNull();
  expect(mockOpen).not.toHaveBeenCalled();
});

it("shares the native token event during conversion and reconciles again on foreground", async () => {
  // Given
  const foreground = jest.spyOn(AppState, "addEventListener");
  const conversion = Promise.withResolvers<Notifications.ExpoPushToken>();
  jest
    .mocked(Notifications.getExpoPushTokenAsync)
    .mockReturnValueOnce(conversion.promise);
  const listener = await startRegistration();

  // When
  await act(async () => listener({ ...devicePushToken }));
  await act(() => conversion.resolve(expoPushToken));

  // Then
  await waitFor(() => expect(registrationPuts()).toHaveLength(1));
  expect(Notifications.getExpoPushTokenAsync).toHaveBeenCalledTimes(1);
  expect(Notifications.getDevicePushTokenAsync).toHaveBeenCalledTimes(1);
  expect(Notifications.getExpoPushTokenAsync).toHaveBeenCalledWith({
    projectId: "synthetic-project",
    devicePushToken,
  });
  expect(JSON.parse(registrationPuts()[0][1].body).expoPushToken).toBe(
    expoPushToken.data,
  );

  // When
  await act(async () => {
    for (const [event, listener] of foreground.mock.calls) {
      if (event === "change") {
        listener("active");
      }
    }
  });

  // Then
  await waitFor(() => expect(registrationPuts()).toHaveLength(2));
  expect(Notifications.getDevicePushTokenAsync).toHaveBeenCalledTimes(2);
  expect(Notifications.getExpoPushTokenAsync).toHaveBeenCalledTimes(2);
  const [first, second] = registrationPuts();
  expect(second[0]).toBe(first[0]);
  expect(second[1].body).toBe(first[1].body);
});

it.each(["guest", "other-account"])(
  "opens an old %s tap through public match navigation without reading the former inbox",
  async (kind) => {
    // Given
    if (kind === "guest") {
      mockAuth0.hasValidCredentials.mockResolvedValue(false);
    }
    await render(<Root />);
    await waitFor(() =>
      expect(session.status).toBe(kind === "guest" ? "guest" : "authenticated"),
    );
    await waitFor(() =>
      expect(
        Notifications.addNotificationResponseReceivedListener,
      ).toHaveBeenCalled(),
    );
    const tap = jest
      .mocked(Notifications.addNotificationResponseReceivedListener)
      .mock.calls.at(-1)?.[0];
    if (!tap) {
      throw new Error("Tap listener must be registered");
    }

    // When
    await act(async () =>
      tap(
        nativeNotificationResponse("system-response", Date.now(), {
          ownerAccountId: "00000000-0000-4000-8000-000000000099",
          notificationId: row.id,
          matchId: row.match.id,
        }),
      ),
    );

    // Then
    await waitFor(() => expect(mockOpen).toHaveBeenCalledTimes(1));
    expect(
      mockFetch.mock.calls.some(([url]) =>
        url.includes(`/accounts/00000000-0000-4000-8000-000000000099/`),
      ),
    ).toBe(false);
    expect(
      mockFetch.mock.calls.some(([, init]) => init.method === "PATCH"),
    ).toBe(false);
  },
);

it("removes native subscriptions after sign-out", async () => {
  // Given
  await render(<Root />);
  await waitFor(() => expect(session.accountId).toBe(ownerId));
  await waitFor(() =>
    expect(Notifications.addNotificationReceivedListener).toHaveBeenCalled(),
  );
  const subscription = jest
    .mocked(Notifications.addNotificationReceivedListener)
    .mock.results.at(-1)?.value;
  // When
  await act(async () => session.signOut());
  await waitFor(() => expect(session.status).toBe("guest"));
  // Then
  expect(subscription?.remove).toHaveBeenCalledTimes(1);
});

it("leaves an old system tap blocked by current maintenance without reading or navigating", async () => {
  // Given: the real admission and lifecycle owners consume a controlled current F12 response.
  const ordinary = mockFetch.getMockImplementation();
  if (!ordinary) {
    throw new Error("Synthetic HTTP implementation is required");
  }
  const access = applicationAccessResponse();
  access.maintenance.active = true;
  mockFetch.mockImplementation((url: string, init: RequestInit) =>
    url.endsWith("application-access")
      ? Promise.resolve(Response.json(access))
      : ordinary(url, init),
  );
  jest.mocked(Notifications.getLastNotificationResponse).mockReturnValue(
    nativeNotificationResponse("system-response", Date.now(), {
      ownerAccountId: ownerId,
      notificationId: row.id,
      matchId: row.match.id,
    }),
  );

  // When
  await render(<Root />);
  await waitFor(() => expect(session.status).toBe("authenticated"));

  // Then
  expect(
    mockFetch.mock.calls.some(([url]) => url.endsWith("application-access")),
  ).toBe(true);
  expect(mockFetch.mock.calls.some(([, init]) => init.method === "PATCH")).toBe(
    false,
  );
  expect(mockOpen).not.toHaveBeenCalled();
  expect(
    Notifications.addNotificationResponseReceivedListener,
  ).not.toHaveBeenCalled();
  expect(Notifications.clearLastNotificationResponse).not.toHaveBeenCalled();
});
