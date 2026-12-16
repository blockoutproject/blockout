import AsyncStorage from "@react-native-async-storage/async-storage";
import { QueryClientProvider } from "@tanstack/react-query";
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import {
  AppState,
  Linking,
  Text,
  View,
  type AppStateStatus,
} from "react-native";
import type { MaintenanceBypass } from "@/features/access/queries/use-application-access";
import { useGuestNavigation } from "@/features/accounts/hooks/use-guest-navigation";
import { createQueryClient } from "@/shared/query/query-client";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { homeHref } from "@/shared/native/home-href";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import {
  AnnouncementProvider,
  useAnnouncementLaunch,
  useAnnouncementEntry,
} from "../announcement-provider";

const mockRead = jest.fn<Promise<Response>, []>();
const mockImage = jest.fn<Promise<Response>, [string, RequestInit]>();
const mockEvent = jest.fn<Promise<Response>, [string, RequestInit]>(
  async () => new Response(null, { status: 204 }),
);
const mockBegin = jest.fn(() => true);
const mockAdvertising = {
  automaticAnnouncementDisplayed: jest.fn(),
  endAnnouncement: jest.fn(),
};
const mockRouter = { replace: jest.fn() };
const mockSession = {
  status: "authenticated",
  subject: "member",
  accountId: "00000000-0000-4000-8000-000000000001",
  getCredentials: jest.fn(async () => ({ accessToken: "synthetic" })),
  clearCredentials: jest.fn(),
};
const mockAccess = {
  ordinary: true,
  gate: "ordinary",
  bypass: undefined as MaintenanceBypass | undefined,
};
const mockDiscovery = { complete: true, loading: false };
let mockPromptPossible = false;
let mockNotificationPending = false;
let mockPath = "/";
const id = "00000000-0000-4000-8000-000000000022";
const imageId = "00000000-0000-4000-8000-000000000023";
const cover = {
  id: imageId,
  url: `/announcements/${id}/images/${imageId}`,
  width: 800,
  height: 600,
};
const active = {
  id,
  endsAt: "2099-12-01T22:00:00Z",
  message: { wordingMode: "shared", title: "Première annonce", images: [] },
};
const client = createQueryClient();

jest.mock("expo-router", () => ({
  ...jest.requireActual("expo-router"),
  usePathname: () => mockPath,
  useRouter: () => mockRouter,
}));
jest.mock("@/features/notifications/native/push-registration", () => ({
  ...jest.requireActual("@/features/notifications/native/push-registration"),
  pushProjectId: "synthetic",
}));
jest.mock("expo-notifications", () => ({
  getLastNotificationResponse: () => (mockNotificationPending ? {} : null),
  getPermissionsAsync: async () => ({
    granted: !mockPromptPossible,
    canAskAgain: true,
  }),
}));
jest.mock("@/shared/api/binary-image-preview", () => ({
  binaryImagePreview: async () => "data:image/png;base64,c3ludGhldGlj",
}));
jest.mock("expo/fetch", () => ({
  fetch: (url: string, init: RequestInit) => {
    if (url.includes("/images/")) {
      return mockImage(url, init);
    }
    return url.endsWith("/events") ? mockEvent(url, init) : mockRead();
  },
}));
jest.mock("@/features/accounts/session/account-session-provider", () => ({
  useAccountSession: () => mockSession,
}));
jest.mock("@/features/accounts/current-account", () =>
  jest.requireMock("@/features/accounts/session/account-session-provider"),
);
jest.mock("@/features/access/queries/use-access-admission", () => ({
  useAccessAdmission: () => mockAccess,
}));
jest.mock("@/features/access/ordinary-request", () => ({
  useOrdinaryRequest: () => ({
    admitted: mockAccess.ordinary,
    bypass: mockAccess.bypass,
    request: (options: unknown) => options,
  }),
}));
jest.mock("@/features/onboarding/discovery-provider", () => ({
  useDiscovery: () => mockDiscovery,
}));
jest.mock("@/features/advertising/advertising-provider", () => ({
  useAdvertising: () => mockAdvertising,
}));
jest.mock("../api/administration", () => ({}));

function Host({ focused }: Readonly<{ focused: boolean }>) {
  const guest = useGuestNavigation();
  const entry = useAnnouncementEntry(
    mockSession.status === "guest" ? "search" : "home",
    focused,
  );
  return (
    <>
      <Text accessibilityRole="button" onPress={guest.continueAsGuest}>
        Continuer
      </Text>
      {entry.badge}
      {entry.reader}
    </>
  );
}

function App({ focused = false }: Readonly<{ focused?: boolean }>) {
  const launch = useAnnouncementLaunch();
  return (
    <QueryClientProvider client={client}>
      <ThemeProvider>
        <ActionFeedbackProvider scopeKey="test">
          <AnnouncementProvider
            key={mockSession.subject}
            launch={launch}
            beginAnnouncement={mockBegin}
          >
            <View onTouchStart={launch.onTouchStart}>
              <Host focused={focused} />
            </View>
          </AnnouncementProvider>
        </ActionFeedbackProvider>
      </ThemeProvider>
    </QueryClientProvider>
  );
}

const api = process.env.EXPO_PUBLIC_API_URL;
const previous = AppState.currentState;
beforeEach(async () => {
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  await AsyncStorage.clear();
  mockSession.status = "authenticated";
  mockSession.subject = "member";
  mockDiscovery.complete = true;
  mockAccess.ordinary = true;
  mockAccess.gate = "ordinary";
  mockAccess.bypass = undefined;
  mockPromptPossible = false;
  mockNotificationPending = false;
  mockPath = "/";
  AppState.currentState = "active";
  mockRead
    .mockReset()
    .mockImplementation(async () => Response.json({ announcement: active }));
});
afterEach(async () => {
  await cleanup();
  client.clear();
  AppState.currentState = previous;
  jest.restoreAllMocks();
  process.env.EXPO_PUBLIC_API_URL = api;
});

const badge = "Annonce du moment";
const modal = "announcement-modal";

it("opens once across account changes and a restart with a live correction", async () => {
  // Given the installation has already displayed this publication.
  await render(<App />);
  await screen.rerender(<App focused />);
  await fireEvent(screen.getByTestId(modal), "show");
  expect(mockBegin.mock.calls).toEqual([[true]]);
  expect(mockRead).toHaveBeenCalledTimes(1);
  mockSession.subject = "other";
  await screen.rerender(<App focused />);
  expect(await screen.findByRole("button", { name: badge })).toBeEnabled();
  expect(screen.queryByTestId(modal)).toBeNull();
  await screen.unmount();
  client.clear();
  const corrected = {
    ...active,
    message: {
      ...active.message,
      url: "https://club.example/inscription",
      images: [cover],
    },
  };
  const download = Promise.withResolvers<Response>();
  mockImage.mockReturnValueOnce(download.promise);
  mockRead.mockImplementation(async () =>
    Response.json({ announcement: corrected }),
  );
  await render(<App />);
  await screen.rerender(<App focused />);
  const reopen = await screen.findByRole("button", { name: badge });
  expect(screen.queryByTestId(modal)).toBeNull();
  expect(mockImage).toHaveBeenCalledTimes(1);

  // When
  await userEvent.press(reopen);
  const loading = await screen.findByRole("progressbar", {
    name: "Chargement de l’image",
  });
  expect(
    screen.getByRole("button", { name: "Fermer l’annonce" }),
  ).toBeEnabled();
  expect(screen.getByRole("button", { name: "En savoir plus" })).toBeEnabled();
  await act(async () => download.resolve(new Response("synthetic image")));
  const image = await screen.findByTestId("announcement-image");
  expect(image.props.cachePolicy).toBe("memory");
  expect(loading).toBeVisible();
  expect(screen.queryByRole("image")).toBeNull();
  await fireEvent(image, "display");

  // Then
  expect(screen.queryByRole("progressbar")).toBeNull();
  expect(
    screen.getByRole("image", { name: "Image de l’annonce" }),
  ).toBeVisible();
  expect(mockImage).toHaveBeenCalledWith(
    process.env.EXPO_PUBLIC_API_URL + cover.url,
    expect.objectContaining({ method: "GET" }),
  );
  expect(mockBegin.mock.calls).toEqual([[true], [false]]);

  // Reopen against a fresh publication check, reusing the completed cover read.
  await userEvent.press(
    screen.getByRole("button", { name: "Fermer l’annonce" }),
  );
  await userEvent.press(screen.getByRole("button", { name: badge }));
  expect(await screen.findByTestId("announcement-image")).toBeOnTheScreen();
  expect(mockRead).toHaveBeenCalledTimes(4);
  expect(mockImage).toHaveBeenCalledTimes(1);
});

it.each([false, true])(
  "reuses the guest continuation read after an intervening touch (%s)",
  async (interrupted) => {
    // Given
    mockSession.status = "guest";
    mockPath = "/sign-in";
    await render(<App />);
    expect(mockRead).not.toHaveBeenCalled();
    const proceed = screen.getByRole("button", { name: "Continuer" });

    // When
    await userEvent.press(proceed);
    expect(mockRouter.replace).toHaveBeenCalledWith(homeHref);
    if (interrupted) {
      await fireEvent(proceed, "touchStart");
    }
    mockPath = "/search";
    await screen.rerender(<App focused />);

    // Then
    if (interrupted) {
      expect(await screen.findByRole("button", { name: badge })).toBeEnabled();
      expect(screen.queryByTestId(modal)).toBeNull();
    } else {
      expect(
        screen.getByRole("header", { name: active.message.title }),
      ).toBeVisible();
    }
    expect(mockRead).toHaveBeenCalledTimes(1);
  },
);

function trackAppState() {
  const listeners = new Set<(state: AppStateStatus) => void>();
  jest.spyOn(AppState, "addEventListener").mockImplementation((_, listener) => {
    listeners.add(listener);
    return { remove: () => listeners.delete(listener) };
  });
  return async (state: AppStateStatus) => {
    await act(() => {
      AppState.currentState = state;
      listeners.forEach((listener) => listener(state));
    });
  };
}

it("shares an unfinished read and keeps the shortcut through rapid screen transitions", async () => {
  const initial = Promise.withResolvers<Response>();
  mockRead.mockReturnValueOnce(initial.promise);
  await render(<App focused />);
  await screen.rerender(<App />);
  await screen.rerender(<App focused />);
  expect(mockRead).toHaveBeenCalledTimes(1);
  await act(async () =>
    initial.resolve(Response.json({ announcement: active })),
  );
  const shortcut = await screen.findByRole("button", { name: badge });

  await screen.rerender(<App />);
  expect(shortcut).toBeOnTheScreen();
  await userEvent.press(shortcut);
  await screen.rerender(<App focused />);
  expect(shortcut).toBeOnTheScreen();
  expect(mockRead).toHaveBeenCalledTimes(1);
  expect(mockBegin).not.toHaveBeenCalled();
});

it("checks a voluntary opening after a background refresh has already started", async () => {
  const change = trackAppState();
  await render(<App focused />);
  const shortcut = await screen.findByRole("button", { name: badge });
  const late = Promise.withResolvers<Response>();
  mockRead
    .mockReturnValueOnce(late.promise)
    .mockResolvedValueOnce(Response.json({}));

  await change("background");
  await change("active");
  await userEvent.press(shortcut);
  await act(async () => late.resolve(Response.json({ announcement: active })));

  expect(mockRead).toHaveBeenCalledTimes(3);
  expect(screen.queryByLabelText(badge)).toBeNull();
  expect(screen.queryByTestId(modal)).toBeNull();
  expect(mockBegin).not.toHaveBeenCalled();
});

it("checks an expired shortcut even on a short trip", async () => {
  const now = Date.now();
  const clock = jest.spyOn(Date, "now").mockReturnValue(now);
  mockRead
    .mockResolvedValueOnce(
      Response.json({
        announcement: { ...active, endsAt: new Date(now + 5000).toISOString() },
      }),
    )
    .mockResolvedValueOnce(Response.json({}));
  await render(<App focused />);
  await screen.findByLabelText(badge);
  await screen.rerender(<App />);

  clock.mockReturnValue(now + 6000);
  await screen.rerender(<App focused />);
  expect(mockRead).toHaveBeenCalledTimes(2);
  expect(screen.queryByLabelText(badge)).toBeNull();
});

it("replaces a pre-background read without accepting its late result", async () => {
  const change = trackAppState();
  const initial = Promise.withResolvers<Response>();
  mockRead.mockReturnValueOnce(initial.promise);
  await render(<App focused />);
  await change("background");
  await change("active");
  expect(mockRead).toHaveBeenCalledTimes(2);
  await screen.findByLabelText(badge);
  await act(async () => initial.resolve(Response.json({})));
  expect(screen.getByLabelText(badge)).toBeOnTheScreen();
  expect(mockBegin).not.toHaveBeenCalled();
});

it.each([false, true])(
  "keeps only an already visible card across a foreground return (shown %s)",
  async (shown) => {
    // Given
    const change = trackAppState();
    const url = "https://club.example/programme";
    mockRead.mockResolvedValueOnce(
      Response.json({
        announcement: { ...active, message: { ...active.message, url } },
      }),
    );
    await render(<App />);
    await screen.rerender(<App focused />);
    const card = screen.getByTestId(modal);
    if (shown) {
      await fireEvent(card, "show");
    }

    // When the publication ends while the app is in the background.
    await change("background");
    mockRead.mockResolvedValueOnce(Response.json({}));
    await change("active");

    // Then the original destination and event attribution survive only on the open card.
    await waitFor(() => expect(screen.queryByLabelText(badge)).toBeNull());
    expect(mockRead).toHaveBeenCalledTimes(2);
    expect(
      mockAdvertising.automaticAnnouncementDisplayed,
    ).toHaveBeenCalledTimes(shown ? 1 : 0);
    if (shown) {
      expect(screen.getByText(active.message.title)).toBeOnTheScreen();
      const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
      await userEvent.press(
        screen.getByRole("button", { name: "En savoir plus" }),
      );
      expect(open.mock.calls).toEqual([[url]]);
      await waitFor(() => expect(mockEvent).toHaveBeenCalledTimes(2));
      expect(
        mockEvent.mock.calls.map(([endpoint, init]) => [
          init.method,
          new URL(endpoint).pathname,
          JSON.parse(String(init.body)),
        ]),
      ).toEqual([
        ["POST", `/announcements/${id}/events`, { kind: "automatic-display" }],
        ["POST", `/announcements/${id}/events`, { kind: "link-click" }],
      ]);
    } else {
      expect(screen.queryByTestId(modal)).toBeNull();
      expect(mockEvent).not.toHaveBeenCalled();
      expect(mockAdvertising.endAnnouncement).toHaveBeenCalledTimes(1);
    }
  },
);

it("starts the member read when access finishes checking before Home receives focus", async () => {
  mockAccess.ordinary = false;
  mockAccess.gate = "checking";
  await render(<App />);
  expect(mockRead).not.toHaveBeenCalled();

  mockAccess.ordinary = true;
  mockAccess.gate = "ordinary";
  await screen.rerender(<App />);
  expect(mockRead).toHaveBeenCalledTimes(1);
  await screen.rerender(<App focused />);

  expect(screen.getByTestId(modal)).toBeOnTheScreen();
  expect(mockBegin.mock.calls).toEqual([[true]]);
  expect(mockRead).toHaveBeenCalledTimes(1);
});

it("keeps the voluntary reader open when maintenance ends and ordinary access continues", async () => {
  // Given a voluntary opening under personal maintenance bypass.
  mockRead.mockResolvedValueOnce(
    Response.json({
      announcement: {
        ...active,
        message: { ...active.message, images: [cover] },
      },
    }),
  );
  mockAccess.ordinary = false;
  mockAccess.gate = "maintenance";
  await render(<App />);
  mockAccess.bypass = {
    subject: mockSession.subject,
    accountId: mockSession.accountId,
  };
  mockAccess.ordinary = true;
  mockAccess.gate = "ordinary";
  await screen.rerender(<App focused />);
  const shortcut = await screen.findByRole("button", { name: badge });
  expect(mockImage).not.toHaveBeenCalled();
  await userEvent.press(shortcut);
  await fireEvent(await screen.findByTestId(modal), "show");

  // When
  const replacement = {
    ...active,
    id: "00000000-0000-4000-8000-000000000033",
    message: { ...active.message, title: "Annonce suivante" },
  };
  mockRead.mockResolvedValueOnce(Response.json({ announcement: replacement }));
  mockAccess.bypass = undefined;
  await screen.rerender(<App focused />);

  // Then the new ordinary read updates the badge without replacing the open card.
  await screen.findByRole("button", { name: badge });
  expect(mockRead).toHaveBeenCalledTimes(3);
  expect(
    screen.getByRole("header", { name: active.message.title }),
  ).toBeVisible();
  expect(
    screen.queryByRole("header", { name: replacement.message.title }),
  ).toBeNull();
  expect(mockBegin.mock.calls).toEqual([[false]]);
  expect(mockAdvertising.endAnnouncement).not.toHaveBeenCalled();
});

it.each<[string, () => void]>([
  [
    "discovery",
    () => {
      mockDiscovery.complete = false;
    },
  ],
  [
    "explicit sign-in",
    () => {
      mockSession.status = "authenticating";
    },
  ],
  [
    "a direct match",
    () => {
      mockPath = "/matches/42";
    },
  ],
  [
    "a pending notification",
    () => {
      mockNotificationPending = true;
    },
  ],
  [
    "a possible notification permission prompt",
    () => {
      mockPromptPossible = true;
    },
  ],
  [
    "a restriction",
    () => {
      mockAccess.ordinary = false;
      mockAccess.gate = "maintenance";
    },
  ],
  [
    "an unknown marker",
    () => {
      jest.spyOn(AsyncStorage, "getItem").mockRejectedValueOnce(new Error());
    },
  ],
  [
    "an expired publication",
    () => {
      mockRead.mockResolvedValueOnce(
        Response.json({
          announcement: { ...active, endsAt: "2020-06-01T00:00:00Z" },
        }),
      );
    },
  ],
  [
    "a consent form",
    () => {
      mockBegin.mockReturnValueOnce(false);
    },
  ],
])("skips automatic display for the run after %s", async (_, arrange) => {
  arrange();
  await render(<App />);
  mockDiscovery.complete = true;
  mockSession.status = "authenticated";
  mockAccess.ordinary = true;
  mockAccess.gate = "ordinary";
  mockPath = "/";
  await screen.rerender(<App focused />);
  expect(screen.queryByTestId(modal)).toBeNull();
  mockNotificationPending = false;
  await screen.rerender(<App />);
  await screen.rerender(<App focused />);
  expect(await screen.findByLabelText(badge)).toBeOnTheScreen();
  expect(screen.queryByTestId(modal)).toBeNull();
});

it("uses late data only for the badge, retries a failed tap and freezes the fresh publication", async () => {
  // Given the launch read finished too late for automatic display.
  const user = userEvent.setup();
  const late = Promise.withResolvers<Response>();
  mockRead.mockReturnValueOnce(late.promise);
  await render(<App />);
  await screen.rerender(<App focused />);
  expect(screen.queryByLabelText(badge)).toBeNull();
  await act(async () => late.resolve(Response.json({ announcement: active })));
  const reopen = await screen.findByRole("button", { name: badge });
  expect(screen.queryByTestId(modal)).toBeNull();
  mockRead.mockRejectedValueOnce(new Error("offline"));
  await user.press(reopen);
  expect(await screen.findByRole("alert")).toBeVisible();
  expect(reopen).toBeEnabled();
  expect(screen.queryByTestId(modal)).toBeNull();

  // When the reader retries after the title changes.
  mockRead.mockResolvedValueOnce(
    Response.json({
      announcement: {
        ...active,
        message: { ...active.message, title: "Correction" },
      },
    }),
  );
  await user.press(reopen);

  // Then each voluntary visit presents its own fresh result.
  expect(
    await screen.findByRole("header", { name: "Correction" }),
  ).toBeVisible();
  expect(screen.queryByRole("alert")).toBeNull();
  expect(mockBegin.mock.calls).toEqual([[false]]);
  const card = screen.getByTestId(modal);
  await fireEvent(card, "show");
  // iOS reports dismissal after the modal has left the test tree.
  const { onDismiss } = card.props;
  await user.press(screen.getByRole("button", { name: "Compris" }));
  expect(screen.queryByTestId(modal)).toBeNull();
  await act(() => onDismiss());
  await user.press(screen.getByRole("button", { name: badge }));
  expect(
    await screen.findByRole("header", { name: active.message.title }),
  ).toBeVisible();
  expect(mockBegin.mock.calls).toEqual([[false], [false]]);
  await screen.unmount();
  await render(<App />);
  await screen.rerender(<App focused />);
  expect(screen.queryByTestId(modal)).toBeNull();
});

it("handles empty reads, failed refreshes and departure during a voluntary read", async () => {
  // Given recent absence also survives short trips. A later refresh discovers a publication.
  const now = Date.now();
  const clock = jest.spyOn(Date, "now").mockReturnValue(now);
  const change = trackAppState();
  mockRead.mockResolvedValueOnce(Response.json({}));
  await render(<App focused />);
  expect(screen.queryByLabelText(badge)).toBeNull();
  await screen.rerender(<App />);
  await screen.rerender(<App focused />);
  expect(mockRead).toHaveBeenCalledTimes(1);
  clock.mockReturnValue(now + 61_000);
  await screen.rerender(<App />);
  await screen.rerender(<App focused />);
  await screen.findByRole("button", { name: badge });
  mockRead.mockRejectedValueOnce(new Error());
  await change("background");
  await change("active");
  expect(screen.queryByRole("alert")).toBeNull();

  // When the reader leaves while the voluntary request is pending.
  const late = Promise.withResolvers<Response>();
  mockRead.mockReturnValueOnce(late.promise);
  await userEvent.press(screen.getByRole("button", { name: badge }));
  expect(
    screen.getByRole("button", { name: badge, busy: true }),
  ).toBeDisabled();
  await screen.rerender(<App />);
  await act(async () => late.resolve(Response.json({ announcement: active })));

  // Then
  expect(mockBegin).not.toHaveBeenCalled();
  mockRead.mockResolvedValueOnce(Response.json({}));
  clock.mockReturnValue(now + 122_000);
  await screen.rerender(<App focused />);
  await waitFor(() => expect(screen.queryByLabelText(badge)).toBeNull());
});
