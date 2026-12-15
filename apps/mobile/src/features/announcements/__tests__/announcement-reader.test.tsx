import {
  act,
  fireEvent,
  render,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import { AccessibilityInfo, AppState, Linking } from "react-native";
import { createGestureController } from "react-native-gesture-handler/jest-utils";
import * as Reanimated from "react-native-reanimated";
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

const mockRecord = jest.fn();
const mockAutomatic = jest.fn();
const mockEnd = jest.fn();
jest.mock("../api/reader", () => ({
  useAnnouncementImage: () => undefined,
  useRecordAnnouncementEvent: () => mockRecord,
}));
jest.mock("../api/administration", () => ({}));
jest.mock("@/features/advertising/advertising-provider", () => ({
  useAdvertising: () => ({
    automaticAnnouncementDisplayed: mockAutomatic,
    endAnnouncement: mockEnd,
  }),
}));

const id = "00000000-0000-4000-8000-000000000022";
const url = "https://example.test/first";
const seen = jest.fn();
const close = jest.fn();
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
  AppState.currentState = previous;
  jest.restoreAllMocks();
  jest.clearAllMocks();
});

it("counts actual visibility once and each accepted press, including a failed handoff", async () => {
  // Given the first handoff stays pending until the native failure arrives.
  const user = userEvent.setup();
  const first = Promise.withResolvers<void>();
  const open = jest
    .spyOn(Linking, "openURL")
    .mockReturnValueOnce(first.promise)
    .mockResolvedValueOnce(undefined);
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
  { actionLabel: "  ", expected: "Compris" },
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
    expect(screen.getAllByRole("button")).toHaveLength(2);

    // When
    await userEvent.press(screen.getByRole("button", { name: expected }));

    // Then
    expect(screen.queryByTestId("announcement-modal")).toBeNull();
    expect(open).not.toHaveBeenCalled();
    expect(mockRecord.mock.calls).toEqual([[id, "voluntary-opening"]]);
    expect(seen).toHaveBeenCalledWith(id);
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

it("releases a presentation lost before native visibility without counting it", async () => {
  await show(true);
  await screen.unmount();
  await waitFor(() => expect(mockEnd).toHaveBeenCalledTimes(1));
  expect(mockRecord).not.toHaveBeenCalled();
  expect(mockAutomatic).not.toHaveBeenCalled();
  expect(seen).not.toHaveBeenCalled();
});
