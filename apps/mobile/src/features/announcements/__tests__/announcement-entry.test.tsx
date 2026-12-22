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
import { AppState, Linking, Text } from "react-native";
import { trackAppState } from "@/shared/native/test-support/app-state";
import { AnnouncementCard } from "../components/announcement-card";
import type { MaintenanceBypass } from "@/features/access/queries/use-application-access";
import { useGuestNavigation } from "@/features/accounts/hooks/use-guest-navigation";
import { createQueryClient } from "@/shared/query/query-client";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { homeHref } from "@/shared/native/home-href";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import {
  AnnouncementProvider,
  useAnnouncementPresentation,
  useAnnouncementEntry,
} from "../announcement-provider";

const mockRead = jest.fn<Promise<Response>, []>();
const mockImage = jest.fn<Promise<Response>, [string, RequestInit]>();
const mockEvent = jest.fn<Promise<Response>, [string, RequestInit]>(
  async () => new Response(null, { status: 204 }),
);
const mockAdvertising = {
  automaticAnnouncementDisplayed: jest.fn(),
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
let consent = {
  privacyOptionsRequired: false,
  privacyOptionsPending: false,
  presentingConsent: false,
};
const privacy = {
  getSnapshot: () => consent,
  subscribe: () => () => undefined,
};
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
  useRootNavigationState: () => ({ routes: [], index: 0 }),
  useSegments: () =>
    mockPath === "/sign-in" ? ["(recovery)"] : ["(ordinary)", mockPath],
  useRouter: () => mockRouter,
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
  const presentation = useAnnouncementPresentation();
  const entry = useAnnouncementEntry(focused);
  return (
    <>
      <Text accessibilityRole="button" onPress={guest.continueAsGuest}>
        Continuer
      </Text>
      {entry}
      {presentation?.reader}
      {!presentation?.priority && <Text>Autres demandes</Text>}
    </>
  );
}

function App({
  focused = false,
  closePreview,
}: Readonly<{ focused?: boolean; closePreview?: () => void }>) {
  return (
    <QueryClientProvider client={client}>
      <ThemeProvider>
        <ActionFeedbackProvider scopeKey="test">
          <AnnouncementProvider key={mockSession.subject} privacy={privacy}>
            <Host focused={focused} />
            {closePreview && (
              <AnnouncementCard
                message={{
                  wordingMode: "shared",
                  title: "Aperçu privé",
                  images: [],
                }}
                onClose={closePreview}
              />
            )}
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
  consent = { ...consent, presentingConsent: false };
  mockPath = "/profile";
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

  // Reopen against a fresh publication check, reusing the completed cover read.
  await userEvent.press(
    screen.getByRole("button", { name: "Fermer l’annonce" }),
  );
  await userEvent.press(screen.getByRole("button", { name: badge }));
  expect(await screen.findByTestId("announcement-image")).toBeOnTheScreen();
  expect(mockRead).toHaveBeenCalledTimes(4);
  expect(mockImage).toHaveBeenCalledTimes(1);
});

it.each(["guest", "authenticated"])(
  "opens over the current screen even after leaving the first page as %s",
  async (status) => {
    // Given a check that has not completed when the initial page appears.
    const response = Promise.withResolvers<Response>();
    mockRead.mockReturnValueOnce(response.promise);
    mockSession.status = status;
    mockPath = status === "guest" ? "/sign-in" : "/";
    await render(<App />);
    if (status === "guest") {
      await userEvent.press(screen.getByRole("button", { name: "Continuer" }));
      mockPath = "/search";
    }
    await screen.rerender(<App focused />);
    expect(screen.queryByTestId(modal)).toBeNull();
    expect(screen.queryByText("Autres demandes")).toBeNull();

    // When the user navigates before the response arrives.
    mockPath = "/profile";
    await screen.rerender(<App />);
    await act(async () =>
      response.resolve(Response.json({ announcement: active })),
    );

    // Then the global reader opens once, without an extra check or an early count.
    const card = await screen.findByTestId(modal);
    expect(mockRead).toHaveBeenCalledTimes(1);
    expect(mockEvent).not.toHaveBeenCalled();
    await fireEvent(card, "show");
    await waitFor(() => expect(mockEvent).toHaveBeenCalledTimes(1));
    expect(JSON.parse(String(mockEvent.mock.calls[0][1].body))).toEqual({
      kind: "automatic-display",
    });
  },
);

it("starts the guest check only on entering ordinary navigation", async () => {
  // Given
  mockSession.status = "guest";
  mockPath = "/sign-in";
  await render(<App />);
  expect(mockRead).not.toHaveBeenCalled();

  // When
  await userEvent.press(screen.getByRole("button", { name: "Continuer" }));
  expect(mockRouter.replace).toHaveBeenCalledWith(homeHref);
  mockPath = "/search";
  await screen.rerender(<App focused />);

  // Then
  expect(
    await screen.findByRole("header", { name: active.message.title }),
  ).toBeVisible();
  expect(mockRead).toHaveBeenCalledTimes(1);
});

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
  expect(screen.getAllByTestId(modal)).toHaveLength(1);
});

it("checks a voluntary opening after a background refresh has already started", async () => {
  await AsyncStorage.setItem("blockout:last-automatic-announcement", id);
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
});

it("rejects a late voluntary opening when a native presentation covers Profile", async () => {
  // Given
  await AsyncStorage.setItem("blockout:last-automatic-announcement", id);
  await render(<App focused />);
  const pending = Promise.withResolvers<Response>();
  mockRead.mockReturnValueOnce(pending.promise);
  await userEvent.press(await screen.findByRole("button", { name: badge }));

  // When
  consent = { ...consent, presentingConsent: true };
  await screen.rerender(<App focused />);
  await act(async () =>
    pending.resolve(Response.json({ announcement: active })),
  );

  // Then
  expect(screen.queryByTestId(modal)).toBeNull();
  expect(mockEvent).not.toHaveBeenCalled();
  consent = { ...consent, presentingConsent: false };
  await screen.rerender(<App focused />);
  expect(screen.queryByTestId(modal)).toBeNull();
  expect(screen.getByRole("button", { name: badge })).toBeEnabled();
});

it("shows a replacement automatically when navigation interrupts a voluntary check", async () => {
  // Given the current announcement has already been displayed.
  await AsyncStorage.setItem("blockout:last-automatic-announcement", id);
  await render(<App focused />);
  const pending = Promise.withResolvers<Response>();
  const replacement = { ...active, id: "00000000-0000-4000-8000-000000000033" };
  mockRead.mockReturnValueOnce(pending.promise);

  // When the reader leaves Profile before the shortcut discovers a new publication.
  await userEvent.press(await screen.findByRole("button", { name: badge }));
  mockPath = "/matches/42";
  await screen.rerender(<App />);
  await act(async () =>
    pending.resolve(Response.json({ announcement: replacement })),
  );

  // Then only the voluntary opening was abandoned.
  await fireEvent(await screen.findByTestId(modal), "show");
  await waitFor(() => expect(mockEvent).toHaveBeenCalledTimes(1));
  expect(JSON.parse(String(mockEvent.mock.calls[0][1].body))).toEqual({
    kind: "automatic-display",
  });
  expect(mockRead).toHaveBeenCalledTimes(2);
});

it("removes the Profile shortcut at its known end without polling or replacing the open card", async () => {
  // Given
  jest.useFakeTimers();
  const endsAt = new Date(Date.now() + 5000).toISOString();
  mockRead.mockResolvedValueOnce(
    Response.json({ announcement: { ...active, endsAt } }),
  );
  try {
    await render(<App focused />);
    await fireEvent(await screen.findByTestId(modal), "show");
    expect(screen.getByRole("button", { name: badge })).toBeEnabled();

    // When
    await act(async () => jest.advanceTimersByTimeAsync(5000));

    // Then
    expect(screen.queryByLabelText(badge)).toBeNull();
    expect(screen.getByText(active.message.title)).toBeVisible();
    expect(mockRead).toHaveBeenCalledTimes(1);
  } finally {
    jest.useRealTimers();
  }
});

it("checks an expired shortcut even on a short trip", async () => {
  await AsyncStorage.setItem("blockout:last-automatic-announcement", id);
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
  expect(await screen.findByTestId(modal)).toBeOnTheScreen();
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
  expect(mockRead).toHaveBeenCalledTimes(1);
});

it("keeps the voluntary reader open when maintenance ends and ordinary access continues", async () => {
  // Given a voluntary opening under personal maintenance bypass.
  await AsyncStorage.setItem("blockout:last-automatic-announcement", id);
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
});

it.each<[string, () => void]>([
  [
    "discovery",
    () => {
      mockDiscovery.complete = false;
    },
  ],
  [
    "sign-in",
    () => {
      mockSession.status = "authenticating";
    },
  ],
  [
    "a restriction",
    () => {
      mockAccess.ordinary = false;
    },
  ],
  [
    "a sheet",
    () => {
      mockPath = "(sheets)";
    },
  ],
  [
    "an existing native consent form",
    () => {
      consent = { ...consent, presentingConsent: true };
    },
  ],
])("presents the announcement once after %s ends", async (_, arrange) => {
  // Given
  arrange();
  await render(<App focused />);
  expect(screen.queryByTestId(modal)).toBeNull();

  // When
  mockDiscovery.complete = true;
  mockSession.status = "authenticated";
  mockAccess.ordinary = true;
  mockPath = "/";
  consent = { ...consent, presentingConsent: false };
  await screen.rerender(<App focused />);

  // Then
  expect(await screen.findByTestId(modal)).toBeOnTheScreen();
  expect(screen.getAllByTestId(modal)).toHaveLength(1);
});

it("keeps an expired result out of the reader and releases other prompts", async () => {
  // Given
  mockRead.mockResolvedValueOnce(
    Response.json({
      announcement: { ...active, endsAt: "2020-06-01T00:00:00Z" },
    }),
  );

  // When
  await render(<App focused />);

  // Then
  expect(await screen.findByText("Autres demandes")).toBeVisible();
  expect(screen.queryByTestId(modal)).toBeNull();
  expect(screen.queryByLabelText(badge)).toBeNull();
});

it("keeps a manually discovered publication eligible on the next launch", async () => {
  // Given a known announcement and an unsuccessful tap.
  const user = userEvent.setup();
  await AsyncStorage.setItem("blockout:last-automatic-announcement", id);
  await render(<App focused />);
  const reopen = await screen.findByRole("button", { name: badge });
  mockRead.mockRejectedValueOnce(new Error("offline"));
  await user.press(reopen);
  expect(await screen.findByRole("alert")).toBeVisible();
  expect(reopen).toBeEnabled();
  expect(screen.queryByTestId(modal)).toBeNull();

  // When a retry discovers another publication.
  const next = { ...active, id: "00000000-0000-4000-8000-000000000033" };
  mockRead.mockResolvedValueOnce(
    Response.json({
      announcement: {
        ...next,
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
  const card = screen.getByTestId(modal);
  await fireEvent(card, "show");
  // iOS reports dismissal after the modal has left the test tree.
  const { onDismiss } = card.props;
  await user.press(screen.getByRole("button", { name: "Compris" }));
  expect(screen.queryByTestId(modal)).toBeNull();
  await act(() => onDismiss());
  expect(screen.queryByTestId(modal)).toBeNull();
  mockRead.mockResolvedValueOnce(Response.json({ announcement: next }));
  await user.press(screen.getByRole("button", { name: badge }));
  expect(
    await screen.findByRole("header", { name: active.message.title }),
  ).toBeVisible();
  await screen.unmount();
  client.clear();
  mockRead.mockResolvedValueOnce(Response.json({ announcement: next }));
  await render(<App focused />);
  expect(await screen.findByTestId(modal)).toBeOnTheScreen();
});

it("handles empty reads, failed refreshes and departure during a voluntary read", async () => {
  // Given recent absence also survives short trips. A later refresh discovers a publication.
  await AsyncStorage.setItem("blockout:last-automatic-announcement", id);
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

  // When the reader taps twice and leaves while the voluntary request is pending.
  const late = Promise.withResolvers<Response>();
  mockRead.mockReturnValueOnce(late.promise);
  await userEvent.press(screen.getByRole("button", { name: badge }));
  const shortcut = screen.getByRole("button", { name: badge, busy: false });
  expect(shortcut).toBeEnabled();
  await userEvent.press(shortcut);
  expect(mockRead).toHaveBeenCalledTimes(4);
  await screen.rerender(<App />);
  await act(async () => late.resolve(Response.json({ announcement: active })));

  // Then
  mockRead.mockResolvedValueOnce(Response.json({}));
  clock.mockReturnValue(now + 122_000);
  await screen.rerender(<App focused />);
  await waitFor(() => expect(screen.queryByLabelText(badge)).toBeNull());
});

it("waits for the local marker and ignores the former mixed viewing history", async () => {
  // Given the network returns first and the former marker might represent a voluntary visit.
  const stored = Promise.withResolvers<string | null>();
  await AsyncStorage.setItem("blockout:last-announcement", id);
  jest.spyOn(AsyncStorage, "getItem").mockReturnValueOnce(stored.promise);
  await render(<App focused />);
  await screen.findByLabelText(badge);
  expect(screen.queryByTestId(modal)).toBeNull();

  // When
  expect(AsyncStorage.getItem).toHaveBeenCalledWith(
    "blockout:last-automatic-announcement",
  );
  await act(async () => stored.resolve(null));
  const card = await screen.findByTestId(modal);

  // Then other prompts wait until native dismissal, not just receipt or first visibility.
  expect(screen.queryByText("Autres demandes")).toBeNull();
  await fireEvent(card, "show");
  expect(screen.queryByText("Autres demandes")).toBeNull();
  const { onDismiss } = card.props;
  await userEvent.press(screen.getByRole("button", { name: "Compris" }));
  await act(() => onDismiss());
  expect(await screen.findByText("Autres demandes")).toBeVisible();
  expect(screen.queryByTestId(modal)).toBeNull();
  expect(mockRead).toHaveBeenCalledTimes(1);
});

it("shows a replacement received on foreground return after the current card closes", async () => {
  // Given the first publication is visible on a match page.
  const change = trackAppState();
  mockPath = "/matches/42";
  await render(<App />);
  const first = await screen.findByTestId(modal);
  await fireEvent(first, "show");

  // When a new ID arrives before the first card is dismissed.
  const replacement = {
    ...active,
    id: "00000000-0000-4000-8000-000000000033",
    message: { ...active.message, title: "Annonce suivante" },
  };
  await change("background");
  mockRead.mockResolvedValueOnce(Response.json({ announcement: replacement }));
  await change("active");
  await waitFor(() => expect(mockRead).toHaveBeenCalledTimes(2));
  expect(screen.getByText(active.message.title)).toBeVisible();
  const { onDismiss } = first.props;
  await userEvent.press(screen.getByRole("button", { name: "Compris" }));
  await act(() => onDismiss());

  // Then each publication has exactly one automatic event on native visibility.
  expect(await screen.findByText(replacement.message.title)).toBeVisible();
  await fireEvent(screen.getByTestId(modal), "show");
  await waitFor(() => expect(mockEvent).toHaveBeenCalledTimes(2));
  expect(
    mockEvent.mock.calls.map(([url, init]) => [
      new URL(url).pathname,
      JSON.parse(String(init.body)).kind,
    ]),
  ).toEqual([
    [`/announcements/${id}/events`, "automatic-display"],
    [`/announcements/${replacement.id}/events`, "automatic-display"],
  ]);
});

it("retries on the next ordinary check after a failed startup without blocking any prompt", async () => {
  // Given
  const change = trackAppState();
  mockRead.mockRejectedValueOnce(new Error("offline"));
  await render(<App focused />);
  expect(await screen.findByText("Autres demandes")).toBeVisible();
  expect(screen.queryByTestId(modal)).toBeNull();

  // When
  await change("background");
  await change("active");

  // Then
  expect(await screen.findByText(active.message.title)).toBeVisible();
  expect(mockRead).toHaveBeenCalledTimes(2);
});

it("waits for native preview dismissal before showing the public announcement", async () => {
  // Given a private preview is open before the ordinary check completes.
  const close = jest.fn();
  const response = Promise.withResolvers<Response>();
  mockRead.mockReturnValueOnce(response.promise);
  await render(<App closePreview={close} />);
  const preview = screen.getByTestId(modal);
  await fireEvent(preview, "show");
  expect(screen.getByText("Aperçu privé")).toBeVisible();

  // When the announcement arrives while the transparent preview occupies the native host.
  await act(async () =>
    response.resolve(Response.json({ announcement: active })),
  );
  await screen.findByLabelText(badge);
  expect(screen.getAllByTestId(modal)).toHaveLength(1);
  expect(mockEvent).not.toHaveBeenCalled();
  const { onDismiss } = preview.props;
  await userEvent.press(
    screen.getByRole("button", { name: "Fermer l’annonce" }),
  );
  expect(close).not.toHaveBeenCalled();
  expect(screen.queryByText(active.message.title)).toBeNull();

  // Then the native dismissal releases the public card without another check.
  await act(() => onDismiss());
  expect(close).toHaveBeenCalledTimes(1);
  await screen.rerender(<App />);
  expect(await screen.findByText(active.message.title)).toBeVisible();
  expect(mockRead).toHaveBeenCalledTimes(1);
  expect(mockEvent).not.toHaveBeenCalled();
});
