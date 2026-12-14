import {
  act,
  fireEvent,
  render,
  screen,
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
  const open = jest
    .spyOn(Linking, "openURL")
    .mockRejectedValueOnce(new Error("Native failure"))
    .mockResolvedValueOnce(undefined);
  await show(true);
  expect(mockRecord).not.toHaveBeenCalled();
  expect(seen).not.toHaveBeenCalled();
  const modal = screen.getByTestId("announcement-modal");
  await fireEvent(modal, "show");
  await fireEvent.press(screen.getByLabelText("Image suivante"));
  expect(screen.getByText("Ateliers")).toBeOnTheScreen();
  expect(screen.getByText("Sponsorisé par Club exemple")).toBeOnTheScreen();
  expect(screen.queryByText("Tout le monde")).toBeNull();
  expect(screen.queryByLabelText("Signaler un problème")).toBeNull();
  const action = screen.getByRole("button", { name: "En savoir plus" });
  await fireEvent.press(action);
  expect(screen.getByRole("alert")).toBeOnTheScreen();
  await fireEvent.press(action);
  await fireEvent(modal, "show");
  expect(open).toHaveBeenLastCalledWith(url);
  expect(mockRecord.mock.calls).toEqual([
    [id, "automatic-display"],
    [id, "link-click"],
    [id, "link-click"],
  ]);
  expect(mockAutomatic).toHaveBeenCalledTimes(1);
  expect(seen.mock.calls).toEqual([[id]]);
});

it.each([undefined, "  ", "Continuer"])(
  "closes a title-only message with label %p without a link event",
  async (actionLabel) => {
    const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
    await show(false, {
      wordingMode: "shared",
      title: "Bienvenue",
      images: [],
      actionLabel,
    });
    await fireEvent(screen.getByTestId("announcement-modal"), "show");
    expect(screen.getByText("Bienvenue")).toBeOnTheScreen();
    expect(screen.queryByLabelText("Signaler un problème")).toBeNull();
    expect(screen.getAllByRole("button")).toHaveLength(2);
    await fireEvent.press(
      screen.getByRole("button", { name: actionLabel?.trim() || "Compris" }),
    );
    expect(screen.queryByTestId("announcement-modal")).toBeNull();
    expect(open).not.toHaveBeenCalled();
    expect(mockRecord.mock.calls).toEqual([[id, "voluntary-opening"]]);
    expect(seen).toHaveBeenCalledWith(id);
    expect(mockAutomatic).not.toHaveBeenCalled();
  },
);

it("keeps a custom link on every slide", async () => {
  const open = jest.spyOn(Linking, "openURL").mockResolvedValue(undefined);
  await show(false, { ...gallery, actionLabel: "Programme" });
  await fireEvent(screen.getByTestId("announcement-modal"), "show");
  await fireEvent.press(screen.getByLabelText("Image suivante"));
  await fireEvent.press(screen.getByRole("button", { name: "Programme" }));
  expect(open).toHaveBeenCalledWith(url);
  expect(mockRecord.mock.calls).toEqual([
    [id, "voluntary-opening"],
    [id, "link-click"],
  ]);
  expect(close).not.toHaveBeenCalled();
});

it.each(["close", "backdrop", "back", "escape"])(
  "dismisses with %s without counting an action",
  async (method) => {
    await show(false);
    const modal = screen.getByTestId("announcement-modal");
    await fireEvent(modal, "show");
    if (method === "close") {
      await fireEvent.press(screen.getByLabelText("Fermer l’annonce"));
    }
    if (method === "backdrop") {
      await fireEvent.press(screen.getByTestId("announcement-backdrop"));
    }
    if (method === "back") {
      await fireEvent(modal, "requestClose");
    }
    if (method === "escape") {
      await fireEvent(
        screen.container.queryAll(
          (node) => node.props.accessibilityViewIsModal,
        )[0],
        "accessibilityEscape",
      );
    }
    expect(screen.queryByTestId("announcement-modal")).toBeNull();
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
