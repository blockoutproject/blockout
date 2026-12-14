import {
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react-native";
import { AppState, Linking } from "react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AnnouncementReader } from "../components/announcement-reader";

const mockRecord = jest.fn();
const mockNavigate = jest.fn();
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
jest.mock("expo-router", () => ({
  ...jest.requireActual("expo-router"),
  useRouter: () => ({ push: mockNavigate }),
}));

const id = "00000000-0000-4000-8000-000000000022";
const url = "https://example.test/first";
const seen = jest.fn();
const close = jest.fn();
const previous = AppState.currentState;

async function show(automatic: boolean) {
  AppState.currentState = "active";
  await render(
    <ThemeProvider>
      <AnnouncementReader
        announcement={{
          id,
          endsAt: "2099-06-14T22:00:00Z",
          message: {
            wordingMode: "per-image",
            images: ["Stage", "Ateliers"].map((text, index) => ({
              text,
              id: String(index),
              url: "/image",
              width: 400,
              height: 500,
            })),
            sponsorName: "Club exemple",
            url,
          },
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

it("reports the displayed public target without a link press or an interval reset", async () => {
  await show(false);
  await fireEvent(screen.getByTestId("announcement-modal"), "show");
  await fireEvent.press(screen.getByLabelText("Signaler un problème"));
  expect(mockNavigate).toHaveBeenCalledWith({
    pathname: "/support",
    params: {
      originScreen: "announcement",
      targetType: "announcement",
      targetId: id,
    },
  });
  expect(mockRecord.mock.calls).toEqual([[id, "voluntary-opening"]]);
  expect(seen).toHaveBeenCalledWith(id);
  expect(mockAutomatic).not.toHaveBeenCalled();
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
