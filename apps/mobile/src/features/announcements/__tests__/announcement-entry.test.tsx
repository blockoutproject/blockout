import AsyncStorage from "@react-native-async-storage/async-storage";
import { QueryClientProvider } from "@tanstack/react-query";
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react-native";
import {
  AppState,
  Linking,
  Text,
  View,
  type AppStateStatus,
} from "react-native";
import * as mobile from "../../../../.generated/mobile";
import type { MaintenanceBypass } from "@/features/access/queries/use-application-access";
import { useGuestNavigation } from "@/features/accounts/hooks/use-guest-navigation";
import { createQueryClient } from "@/shared/query/query-client";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import {
  AnnouncementProvider,
  useAnnouncementLaunch,
  useAnnouncementEntry,
} from "../announcement-provider";

const mockRead = jest.fn<Promise<Response>, []>();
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
jest.mock("expo/fetch", () => ({
  fetch: (url: string) =>
    url.endsWith("/events")
      ? Promise.resolve(new Response(null, { status: 204 }))
      : mockRead(),
}));
jest.mock("@/features/accounts/current-account", () => ({
  useAccountSession: () => mockSession,
}));
jest.mock("@/features/accounts/session/account-session-provider", () => ({
  useAccountSession: () => mockSession,
}));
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
      <Text onPress={guest.continueAsGuest}>Continuer</Text>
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
  jest.clearAllMocks();
  jest.restoreAllMocks();
  process.env.EXPO_PUBLIC_API_URL = api;
});

const badge = "Annonce du moment";
const modal = "announcement-modal";

it("opens once across account changes and a restart with a live correction", async () => {
  await render(<App />);
  await screen.rerender(<App focused />);
  await fireEvent(screen.getByTestId(modal), "show");
  expect(mockBegin.mock.calls).toEqual([[true]]);
  expect(mockRead).toHaveBeenCalledTimes(1);
  mockSession.subject = "other";
  await screen.rerender(<App focused />);
  expect(await screen.findByLabelText(badge)).toBeOnTheScreen();
  expect(screen.queryByTestId(modal)).toBeNull();
  await screen.unmount();
  client.clear();
  const corrected = {
    ...active,
    message: { ...active.message, url: "https://club.example/inscription" },
  };
  mockRead.mockImplementation(async () =>
    Response.json({ announcement: corrected }),
  );
  await render(<App />);
  await screen.rerender(<App focused />);
  expect(await screen.findByLabelText(badge)).toBeOnTheScreen();
  expect(screen.queryByTestId(modal)).toBeNull();
  await fireEvent.press(screen.getByLabelText(badge));
  expect(await screen.findByLabelText("En savoir plus")).toBeOnTheScreen();
  expect(mockBegin.mock.calls).toEqual([[true], [false]]);
});

it.each([false, true])(
  "reuses the guest continuation read after an intervening touch (%s)",
  async (interrupted) => {
    mockSession.status = "guest";
    mockPath = "/sign-in";
    await render(<App />);
    expect(mockRead).not.toHaveBeenCalled();
    await fireEvent.press(screen.getByText("Continuer"));
    if (interrupted) {
      await fireEvent(screen.getByText("Continuer"), "touchStart");
    }
    mockPath = "/search";
    await screen.rerender(<App focused />);
    if (interrupted) {
      expect(await screen.findByLabelText(badge)).toBeOnTheScreen();
      expect(screen.queryByTestId(modal)).toBeNull();
    } else {
      expect(screen.getByText(active.message.title)).toBeOnTheScreen();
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

it.each(["screen", "foreground"])(
  "keeps the new badge when the initial empty read finishes after a %s return",
  async (destination) => {
    const change = trackAppState();
    const initial = Promise.withResolvers<Response>();
    mockRead.mockReturnValueOnce(initial.promise);
    await render(<App />);
    await screen.rerender(<App focused />);
    expect(mockRead).toHaveBeenCalledTimes(1);

    if (destination === "screen") {
      await screen.rerender(<App />);
      await screen.rerender(<App focused />);
    } else {
      await change("background");
      await change("active");
    }

    expect(mockRead).toHaveBeenCalledTimes(2);
    await screen.findByLabelText(badge);
    await act(async () => initial.resolve(Response.json({})));
    expect(screen.getByLabelText(badge)).toBeOnTheScreen();
    expect(mockBegin).not.toHaveBeenCalled();
  },
);

it.each([false, true])(
  "keeps only an already visible card across a foreground return (shown %s)",
  async (shown) => {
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
    await change("background");
    mockRead.mockResolvedValueOnce(Response.json({}));
    await change("active");
    await waitFor(() => expect(screen.queryByLabelText(badge)).toBeNull());
    expect(mockRead).toHaveBeenCalledTimes(2);
    expect(
      mockAdvertising.automaticAnnouncementDisplayed,
    ).toHaveBeenCalledTimes(shown ? 1 : 0);
    if (shown) {
      expect(screen.getByText(active.message.title)).toBeOnTheScreen();
      const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
      const record = jest.spyOn(mobile, "recordAnnouncementEvent");
      await fireEvent.press(screen.getByLabelText("En savoir plus"));
      expect(open).toHaveBeenCalledWith(url);
      await waitFor(() =>
        expect(record).toHaveBeenCalledWith(
          id,
          { kind: "link-click" },
          expect.anything(),
        ),
      );
    } else {
      expect(screen.queryByTestId(modal)).toBeNull();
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
  await fireEvent.press(await screen.findByLabelText(badge));
  await fireEvent(await screen.findByTestId(modal), "show");

  mockRead.mockResolvedValueOnce(Response.json({}));
  mockAccess.bypass = undefined;
  await screen.rerender(<App focused />);

  expect(screen.getByText(active.message.title)).toBeOnTheScreen();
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
  const late = Promise.withResolvers<Response>();
  mockRead.mockReturnValueOnce(late.promise);
  await render(<App />);
  await screen.rerender(<App focused />);
  expect(screen.queryByLabelText(badge)).toBeNull();
  await act(async () => late.resolve(Response.json({ announcement: active })));
  await screen.findByLabelText(badge);
  expect(screen.queryByTestId(modal)).toBeNull();
  mockRead.mockRejectedValueOnce(new Error("offline"));
  await fireEvent.press(screen.getByLabelText(badge));
  expect(await screen.findByRole("alert")).toBeOnTheScreen();
  expect(screen.queryByTestId(modal)).toBeNull();
  mockRead.mockResolvedValueOnce(
    Response.json({
      announcement: {
        ...active,
        message: { ...active.message, title: "Correction" },
      },
    }),
  );
  await fireEvent.press(screen.getByLabelText(badge));
  expect(await screen.findByText("Correction")).toBeOnTheScreen();
  expect(mockBegin.mock.calls).toEqual([[false]]);
  await fireEvent(screen.getByTestId(modal), "show");
  const { onDismiss } = screen.getByTestId(modal).props;
  await fireEvent.press(screen.getByRole("button", { name: "Compris" }));
  expect(screen.queryByTestId(modal)).toBeNull();
  await act(() => onDismiss());
  await fireEvent.press(screen.getByLabelText(badge));
  expect(await screen.findByText(active.message.title)).toBeOnTheScreen();
  expect(mockBegin.mock.calls).toEqual([[false], [false]]);
  await screen.unmount();
  await render(<App />);
  await screen.rerender(<App focused />);
  expect(screen.queryByTestId(modal)).toBeNull();
});

it("handles empty reads, failed refreshes and departure during a voluntary read", async () => {
  mockRead.mockResolvedValueOnce(Response.json({}));
  await render(<App focused />);
  expect(screen.queryByLabelText(badge)).toBeNull();
  await screen.rerender(<App />);
  await screen.rerender(<App focused />);
  await screen.findByLabelText(badge);
  mockRead.mockRejectedValueOnce(new Error());
  await screen.rerender(<App />);
  await screen.rerender(<App focused />);
  expect(screen.queryByRole("alert")).toBeNull();
  const late = Promise.withResolvers<Response>();
  mockRead.mockReturnValueOnce(late.promise);
  await fireEvent.press(screen.getByLabelText(badge));
  await screen.rerender(<App />);
  await act(async () => late.resolve(Response.json({ announcement: active })));
  expect(mockBegin).not.toHaveBeenCalled();
  mockRead.mockResolvedValueOnce(Response.json({}));
  await screen.rerender(<App focused />);
  await waitFor(() => expect(screen.queryByLabelText(badge)).toBeNull());
});
