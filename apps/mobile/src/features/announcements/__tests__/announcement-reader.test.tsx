import * as Reanimated from "react-native-reanimated";
import {
  act,
  fireEvent,
  render,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import {
  AccessibilityInfo,
  Alert,
  AppState,
  Linking,
  Text,
} from "react-native";
import { observeMotion } from "@/features/support/test-support/accelerometer";
import AsyncStorage from "@react-native-async-storage/async-storage";
import { QueryClientProvider } from "@tanstack/react-query";
import { router, Stack } from "expo-router";
import { renderRouter } from "expo-router/testing-library";
import { createQueryClient } from "@/shared/query/query-client";
import { trackAppState } from "@/shared/native/test-support/app-state";
import { nativeAlertAction } from "@/shared/native/test-support/native-alert";
import { useSupportEntry } from "@/features/support/support-entry";
import {
  AnnouncementProvider,
  useAnnouncementPresentation,
} from "../announcement-provider";
import { createGestureController } from "react-native-gesture-handler/jest-utils";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import type { Announcement } from "../api/reader";
import { AnnouncementReader } from "../components/announcement-reader";

jest.mock("react-native-reanimated", () => {
  const native = jest.requireMock("react-native-reanimated/mock");
  return {
    ...native,
    __esModule: true,
    withTiming: jest.fn(native.withTiming),
  };
});

const mockRead = jest.fn<Promise<Response>, []>();
jest.mock("expo/fetch", () => ({ fetch: () => mockRead() }));
jest.mock("@/features/access/admission", () => ({
  useAccessAdmission: () => ({ ordinary: true }),
}));
jest.mock("@/features/access/ordinary-request", () => ({
  useOrdinaryRequest: () => ({
    admitted: true,
    request: (options: unknown) => options,
  }),
}));
jest.mock("@/features/accounts/current-account", () => ({
  useAccountSession: () => ({ status: "guest" }),
}));
jest.mock("@/features/onboarding/discovery-provider", () => ({
  useDiscovery: () => ({ complete: true }),
}));

const mockRecord = jest.fn();
const mockAutomatic = jest.fn();
jest.mock("../api/reader", () => ({
  ...jest.requireActual("../api/reader"),
  useAnnouncementImage: () => undefined,
  useRecordAnnouncementEvent: () => mockRecord,
}));
jest.mock("../api/administration", () => ({}));
jest.mock("@/features/advertising/advertising-provider", () => ({
  useAdvertising: () => ({
    automaticAnnouncementDisplayed: mockAutomatic,
  }),
}));

const id = "00000000-0000-4000-8000-000000000022";
const url = "https://example.test/first";
const seen = jest.fn();
const close = jest.fn();
const api = process.env.EXPO_PUBLIC_API_URL;
const previous = AppState.currentState;

const gallery: Announcement["message"] = {
  wordingMode: "per-image",
  images: ["Stage", "Ateliers"].map((title, index) => ({
    title,
    id: String(index),
    url: "/image",
    width: 400,
    height: 500,
  })),
  sponsorName: "Club exemple",
  url,
};

async function show(automatic: boolean, message = gallery) {
  AppState.currentState = "active";
  await render(
    <ThemeProvider>
      <AnnouncementReader
        announcement={{
          id,
          endsAt: "2099-06-14T22:00:00Z",
          message,
        }}
        automatic={automatic}
        markSeen={seen}
        onClose={close}
      />
    </ThemeProvider>,
  );
}

afterEach(() => {
  if (api === undefined) {
    delete process.env.EXPO_PUBLIC_API_URL;
  } else {
    process.env.EXPO_PUBLIC_API_URL = api;
  }
  AppState.currentState = previous;
  jest.useRealTimers();
  jest.restoreAllMocks();
});

it("counts actual visibility once and each accepted press, including a failed handoff", async () => {
  // Given the first handoff stays pending until the native failure arrives.
  const user = userEvent.setup();
  const first = Promise.withResolvers<void>();
  const open = jest
    .spyOn(Linking, "openURL")
    .mockReturnValueOnce(first.promise)
    .mockResolvedValue(undefined);
  await show(true);
  expect(mockRecord).not.toHaveBeenCalled();
  expect(seen).not.toHaveBeenCalled();
  const modal = screen.getByTestId("announcement-modal");
  await fireEvent(modal, "show");
  expect(screen.getByText("Sponsorisé par Club exemple")).toBeVisible();
  await user.press(screen.getByRole("button", { name: "Image suivante" }));
  expect(screen.getByRole("header", { name: "Ateliers" })).toBeVisible();
  expect(screen.getByText("Sponsorisé par Club exemple")).toBeVisible();
  expect(screen.queryByText("Tout le monde")).toBeNull();
  expect(screen.queryByLabelText("Signaler un problème")).toBeNull();
  expect(open).not.toHaveBeenCalled();
  expect(mockRecord.mock.calls).toEqual([[id, "automatic-display"]]);

  // When a second press arrives before the first handoff settles.
  const action = screen.getByRole("button", { name: "En savoir plus" });
  await user.press(action);
  expect(action).toBeBusy();
  expect(action).toBeDisabled();
  expect(
    screen.getByRole("button", { name: "Fermer l’annonce" }),
  ).toBeEnabled();
  await user.press(action);
  expect(open.mock.calls).toEqual([[url]]);
  expect(mockRecord.mock.calls).toEqual([
    [id, "automatic-display"],
    [id, "link-click"],
  ]);
  await act(() => first.reject(new Error("Native failure")));
  expect(await screen.findByRole("alert")).toBeVisible();
  expect(action).toBeEnabled();
  expect(open).toHaveBeenCalledTimes(1);
  await user.press(action);
  await fireEvent(modal, "show");

  // Then only the explicit retry counts again, even if the native show repeats.
  expect(open.mock.calls).toEqual([[url], [url]]);
  expect(screen.queryByRole("alert")).toBeNull();
  expect(screen.getByRole("header", { name: "Ateliers" })).toBeVisible();
  expect(mockRecord.mock.calls).toEqual([
    [id, "automatic-display"],
    [id, "link-click"],
    [id, "link-click"],
  ]);
  expect(mockAutomatic).toHaveBeenCalledTimes(1);
  expect(seen.mock.calls).toEqual([[id]]);
});

it.each([
  { actionLabel: undefined, expected: "Compris" },
  { actionLabel: "Continuer", expected: "Continuer" },
])(
  "closes a title-only message with label $actionLabel without a link event",
  async ({ actionLabel, expected }) => {
    // Given
    const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
    await show(false, {
      wordingMode: "shared",
      title: "Bienvenue",
      images: [],
      actionLabel,
    });
    await fireEvent(screen.getByTestId("announcement-modal"), "show");
    expect(screen.getByRole("header", { name: "Bienvenue" })).toBeVisible();
    expect(screen.queryByLabelText("Signaler un problème")).toBeNull();
    expect(
      screen.getByRole("button", { name: "Fermer l’annonce" }),
    ).toBeEnabled();

    // When
    await userEvent.press(screen.getByRole("button", { name: expected }));

    // Then
    expect(screen.queryByTestId("announcement-modal")).toBeNull();
    expect(open).not.toHaveBeenCalled();
    expect(mockRecord.mock.calls).toEqual([[id, "voluntary-opening"]]);
    expect(seen).not.toHaveBeenCalled();
    expect(mockAutomatic).not.toHaveBeenCalled();
  },
);

it("keeps a custom link on every slide", async () => {
  // Given
  const user = userEvent.setup();
  const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
  await show(false, { ...gallery, actionLabel: "Programme" });
  await fireEvent(screen.getByTestId("announcement-modal"), "show");

  // When
  expect(screen.getByRole("header", { name: "Stage" })).toBeVisible();
  await user.press(screen.getByRole("button", { name: "Programme" }));
  expect(open.mock.calls).toEqual([[url]]);
  await user.press(screen.getByRole("button", { name: "Image suivante" }));
  expect(screen.getByRole("header", { name: "Ateliers" })).toBeVisible();
  await user.press(screen.getByRole("button", { name: "Programme" }));

  // Then
  expect(open.mock.calls).toEqual([[url], [url]]);
  expect(screen.getByRole("header", { name: "Ateliers" })).toBeVisible();
  expect(mockAutomatic).not.toHaveBeenCalled();
  expect(mockRecord.mock.calls).toEqual([
    [id, "voluntary-opening"],
    [id, "link-click"],
    [id, "link-click"],
  ]);
  expect(close).not.toHaveBeenCalled();
});

it.each(["close", "backdrop", "back", "escape"])(
  "dismisses with %s without counting an action",
  async (method) => {
    // Given
    const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
    await show(false);
    const modal = screen.getByTestId("announcement-modal");
    await fireEvent(modal, "show");

    // When
    if (method === "close") {
      await userEvent.press(
        screen.getByRole("button", { name: "Fermer l’annonce" }),
      );
    } else if (method === "backdrop") {
      await userEvent.press(screen.getByTestId("announcement-backdrop"));
    } else if (method === "back") {
      await fireEvent(modal, "requestClose");
    } else {
      await fireEvent(
        screen.container.queryAll(
          (node) => node.props.accessibilityViewIsModal,
        )[0],
        "accessibilityEscape",
      );
    }

    // Then
    expect(screen.queryByTestId("announcement-modal")).toBeNull();
    expect(open).not.toHaveBeenCalled();
    expect(mockRecord.mock.calls).toEqual([[id, "voluntary-opening"]]);
  },
);

async function showForSwipe(automatic: boolean) {
  const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
  await show(automatic);
  const modal = screen.getByTestId("announcement-modal");
  await fireEvent(modal, "show");
  await fireEvent(screen.getByTestId("announcement-card"), "layout", {
    nativeEvent: { layout: { width: 350, height: 500 } },
  });
  const pan = createGestureController("announcement-swipe");
  const timing = jest.mocked(Reanimated.withTiming).mockClear();
  return { pan, timing, modal, open };
}

it.each([
  [100, 0, 0, false],
  [-100, 0, 0, true],
  [0, -100, 0, false],
  [0, 100, 0, false],
  [-70, 70, 0, false],
  [40, 0, 800, false],
] as const)(
  "dismisses an accepted drag (%i, %i) at speed %i with reduced motion %s",
  async (translationX, translationY, velocityX, reducedMotion) => {
    jest
      .mocked(AccessibilityInfo.isReduceMotionEnabled)
      .mockResolvedValueOnce(reducedMotion);
    const { pan, timing, open } = await showForSwipe(false);
    await act(() => {
      pan.begin();
      pan.activate();
      pan.update({ translationX, translationY });
      pan.end({ translationX, translationY, velocityX, velocityY: 0 });
    });
    if (reducedMotion) {
      expect(timing).not.toHaveBeenCalled();
    } else {
      expect(timing).toHaveBeenCalledWith(
        expect.objectContaining({ opacity: 0 }),
        expect.anything(),
        expect.any(Function),
      );
    }
    expect(screen.queryByTestId("announcement-modal")).toBeNull();
    expect(open).not.toHaveBeenCalled();
    expect(mockRecord.mock.calls).toEqual([[id, "voluntary-opening"]]);
  },
);

it("returns a short, reversed or cancelled drag to rest without a click", async () => {
  const { pan, timing, modal, open } = await showForSwipe(true);
  await act(() => {
    pan.begin();
    pan.activate();
    pan.end({ translationX: 35, velocityX: 900 });
    pan.begin();
    pan.activate();
    pan.end({ translationX: 76, velocityX: -900 });
    pan.begin();
    pan.activate();
    pan.cancel({ translationY: 200 });
  });
  expect(timing).toHaveBeenCalledTimes(3);
  for (const [target] of timing.mock.calls) {
    expect(target).toMatchObject({ x: 0, y: 0, opacity: 1 });
  }
  expect(modal).toBeOnTheScreen();
  expect(open).not.toHaveBeenCalled();
  expect(mockRecord.mock.calls).toEqual([[id, "automatic-display"]]);
});

it.each(["expiry", "background"])(
  "discards a first native show after %s",
  async (reason) => {
    await show(true);
    if (reason === "expiry") {
      jest
        .spyOn(Date, "now")
        .mockReturnValue(Date.parse("2099-06-14T22:00:00Z"));
    } else {
      AppState.currentState = "background";
    }
    await fireEvent(screen.getByTestId("announcement-modal"), "show");
    expect(close).toHaveBeenCalledTimes(1);
    expect(mockRecord).not.toHaveBeenCalled();
    expect(mockAutomatic).not.toHaveBeenCalled();
    expect(seen).not.toHaveBeenCalled();
  },
);

it("does not count a presentation lost before native visibility", async () => {
  await show(true);
  await screen.unmount();
  expect(mockRecord).not.toHaveBeenCalled();
  expect(mockAutomatic).not.toHaveBeenCalled();
  expect(seen).not.toHaveBeenCalled();
});

const consent = {
  privacyOptionsRequired: false,
  privacyOptionsPending: false,
  presentingConsent: false,
};
const privacy = {
  getSnapshot: () => consent,
  subscribe: () => () => undefined,
};

function ReaderHost() {
  const presentation = useAnnouncementPresentation();
  useSupportEntry({
    enabled: !presentation?.reader && !presentation?.contentModal,
    accountId: null,
    setReportPending: presentation?.setReportPending,
  });
  return (
    <>
      <Stack screenOptions={{ headerShown: false, animation: "none" }} />
      {presentation?.reader}
      {presentation?.available && <Text>Publication disponible</Text>}
    </>
  );
}

/** Exercise the real Expo root and app stack, including the public sign-in route. */
async function openMatch(client: ReturnType<typeof createQueryClient>) {
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  AppState.currentState = "active";
  await AsyncStorage.clear();
  await renderRouter(
    {
      _layout: () => (
        <QueryClientProvider client={client}>
          <ThemeProvider>
            <AnnouncementProvider privacy={privacy}>
              <ReaderHost />
            </AnnouncementProvider>
          </ThemeProvider>
        </QueryClientProvider>
      ),
      "(ordinary)/_layout": () => <Stack />,
      "(ordinary)/match": () => <Text>Match</Text>,
      "(ordinary)/profile": () => <Text>Profil</Text>,
      "(ordinary)/administration/stream-links/filters": () => (
        <Text>Filtres</Text>
      ),
      "(recovery)/_layout": () => <Stack />,
      "(recovery)/sign-in": () => <Text>Connexion</Text>,
      "match-document": () => <Text>Feuille</Text>,
      support: () => <Text>Assistance</Text>,
    },
    { initialUrl: "/match" },
  );
  await screen.findByText("Match");
  await waitFor(() => expect(mockRead).toHaveBeenCalledTimes(1));
}

it("keeps sign-in excluded beneath support even with an ordinary route further back", async () => {
  // Given
  const change = trackAppState();
  const client = createQueryClient();
  mockRead.mockReset().mockResolvedValueOnce(Response.json({}));
  await openMatch(client);
  await act(() => router.push("/sign-in"));
  await act(() => router.push("/support"));

  // When
  await change("background");
  await change("active");

  // Then
  expect(screen.getByText("Assistance")).toBeVisible();
  expect(mockRead).toHaveBeenCalledTimes(1);
  expect(screen.queryByTestId("announcement-modal")).toBeNull();
  await screen.unmount();
  client.clear();
});

it("ignores shakes until the native consent form closes", async () => {
  // Given
  const shake = observeMotion();
  const client = createQueryClient();
  const snapshot = jest.spyOn(privacy, "getSnapshot").mockReturnValue({
    ...consent,
    presentingConsent: true,
  });
  mockRead.mockReset().mockResolvedValueOnce(Response.json({}));
  await openMatch(client);

  // When
  await shake();

  // Then
  expect(Alert.alert).not.toHaveBeenCalled();
  snapshot.mockRestore();
  await act(() => router.push("/profile"));
  await shake();
  expect(Alert.alert).toHaveBeenCalledTimes(1);
  await act(() => nativeAlertAction("Annuler")());
  await screen.unmount();
  client.clear();
});

const publication = {
  announcement: {
    id,
    endsAt: "2099-12-01T22:00:00Z",
    message: { wordingMode: "shared", title: "Bienvenue", images: [] },
  },
};

it("keeps a late announcement behind a stale report confirmation even after another shake", async () => {
  // Given
  const shake = observeMotion();
  const client = createQueryClient();
  const late = Promise.withResolvers<Response>();
  mockRead.mockReset().mockReturnValueOnce(late.promise);
  await openMatch(client);
  await shake();

  // When
  await act(() => router.push("/profile"));
  await act(async () => late.resolve(Response.json(publication)));
  await screen.findByText("Publication disponible");
  await shake();

  // Then
  expect(Alert.alert).toHaveBeenCalledTimes(1);
  expect(screen.queryByTestId("announcement-modal")).toBeNull();
  await act(() => nativeAlertAction("Ouvrir")());
  expect(screen).toHavePathname("/profile");
  await screen.findByTestId("announcement-modal");
  await screen.unmount();
  client.clear();
});

it.each([
  ["Match", "/match"],
  ["Feuille", "/match-document"],
  ["Filtres", "/administration/stream-links/filters"],
])(
  "defers a foreground result through support from %s until the last cover closes",
  async (label, route) => {
    // Given an ordinary screen with no publication at startup.
    const change = trackAppState();
    const shake = observeMotion();
    const client = createQueryClient();
    const user = userEvent.setup();
    mockRead
      .mockReset()
      .mockResolvedValueOnce(Response.json({}))
      .mockResolvedValueOnce(Response.json(publication));
    await openMatch(client);
    if (route !== "/match") {
      await act(() => router.push(route));
    }
    await shake();
    await act(() => nativeAlertAction("Ouvrir")());
    expect(screen.getByText("Assistance")).toBeVisible();

    // When the second check completes under an active cover.
    await change("background");
    await change("active");
    await screen.findByText("Publication disponible");
    expect(screen.queryByTestId("announcement-modal")).toBeNull();
    expect(mockRecord).not.toHaveBeenCalled();
    await act(() => router.back());
    expect(screen.getByText(label)).toBeVisible();
    if (route !== "/match") {
      expect(screen.queryByTestId("announcement-modal")).toBeNull();
      await act(() => router.back());
    }

    // Then native visibility counts the same result once, with no dismissal read.
    const card = await screen.findByTestId("announcement-modal");
    expect(mockRecord).not.toHaveBeenCalled();
    await fireEvent(card, "show");
    await fireEvent(card, "show");
    const { onDismiss } = card.props;
    await user.press(screen.getByRole("button", { name: "Compris" }));
    await act(() => onDismiss());
    expect(screen.queryByTestId("announcement-modal")).toBeNull();
    expect(mockRead).toHaveBeenCalledTimes(2);
    expect(mockRecord.mock.calls).toEqual([[id, "automatic-display"]]);
    await screen.unmount();
    client.clear();
  },
);
