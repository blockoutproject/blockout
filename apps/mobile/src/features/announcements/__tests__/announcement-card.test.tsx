import { fireEvent, render, screen } from "@testing-library/react-native";
import { AccessibilityInfo, ScrollView } from "react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { useAnnouncementImage } from "../api/reader";
import { AnnouncementCard } from "../components/announcement-card";

jest.mock("../api/reader", () => ({ useAnnouncementImage: jest.fn() }));
jest.mock("../api/administration", () => ({
  useOperatorImage: ({ id }: { id: string }) => "file:///" + id + ".jpg",
}));

function carousel() {
  return screen.container.queryAll((node) => node.props.pagingEnabled)[0];
}

it("keeps a single loading state until native display without blocking the reader", async () => {
  const close = jest.fn();
  const image = jest.mocked(useAnnouncementImage);
  const card = () => (
    <ThemeProvider>
      <AnnouncementCard
        onClose={close}
        reader={{
          id: "summer",
          visible: true,
          onShow: jest.fn(),
          onDismiss: jest.fn(),
          onLink: jest.fn(),
        }}
        message={{
          wordingMode: "shared",
          title: "Stage",
          images: [{ id: "cover", url: "/cover", width: 400, height: 500 }],
        }}
      />
    </ThemeProvider>
  );
  image.mockReturnValue(null);
  await render(card());
  const loading = screen.getByRole("progressbar", {
    name: "Chargement de l’image",
  });
  expect(screen.getByText("Stage")).toBeVisible();
  expect(screen.getByRole("button", { name: "Compris" })).toBeEnabled();
  expect(screen.getByLabelText("Fermer l’annonce")).toBeEnabled();

  image.mockReturnValue("data:image/png;base64,c3ludGhldGlj");
  await screen.rerender(card());
  expect(loading).toBeOnTheScreen();
  expect(screen.queryByRole("image")).toBeNull();
  const nativeImage = screen.getByTestId("announcement-image");
  expect(nativeImage).toHaveProp("cachePolicy", "none");
  await fireEvent(nativeImage, "display");
  expect(screen.queryByRole("progressbar")).toBeNull();
  expect(
    screen.getByRole("image", { name: "Image de l’annonce" }),
  ).toBeVisible();

  image.mockReturnValue(undefined);
  await screen.rerender(card());
  expect(screen.queryByRole("progressbar")).toBeNull();
  expect(screen.getByLabelText("Image indisponible")).toBeVisible();
});

it("keeps the sponsor and disabled common action across slides even when the first image fails", async () => {
  jest
    .mocked(AccessibilityInfo.isReduceMotionEnabled)
    .mockResolvedValueOnce(true);
  await render(
    <ThemeProvider>
      <AnnouncementCard
        onClose={jest.fn()}
        message={{
          wordingMode: "per-image",
          sponsorName: "Club exemple",
          url: "https://example.test",
          images: [
            {
              id: "portrait",
              url: "/portrait",
              width: 400,
              height: 500,
              title: "Le stage",
            },
            {
              id: "landscape",
              url: "/landscape",
              width: 1600,
              height: 900,
              title: "Les ateliers",
            },
          ],
        }}
      />
    </ThemeProvider>,
  );

  await fireEvent(carousel(), "layout", {
    nativeEvent: { layout: { width: 280 } },
  });
  expect(screen.getByRole("progressbar")).toBeOnTheScreen();
  await fireEvent(screen.getByTestId("announcement-image"), "error", {
    nativeEvent: { error: "Decode failed" },
  });
  expect(screen.queryByRole("progressbar")).toBeNull();
  expect(screen.getByLabelText("Image indisponible").parent).toHaveStyle({
    aspectRatio: 4 / 5,
  });
  expect(screen.getByText("Le stage")).toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Image précédente" }),
  ).toBeDisabled();
  await fireEvent.press(screen.getByRole("button", { name: "Image suivante" }));
  expect(ScrollView.prototype.scrollTo).toHaveBeenCalledWith({
    x: 280,
    animated: false,
  });
  await fireEvent(screen.getByTestId("announcement-image"), "display");
  expect(screen.getByRole("image")).toHaveStyle({ aspectRatio: 4 / 5 });
  expect(screen.getByText("Les ateliers")).toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "Image suivante" })).toBeDisabled();
  expect(screen.getByText("Sponsorisé par Club exemple")).toBeOnTheScreen();
  expect(screen.queryByText("Tout le monde")).toBeNull();
  expect(screen.getByRole("button", { name: "En savoir plus" })).toBeDisabled();
});

it("keeps the selected page across rapid presses, swipes, resizing and a shorter list", async () => {
  const images = ["Stage", "Ateliers", "Finale"].map((title) => ({
    id: title,
    url: "/" + title,
    width: 400,
    height: 500,
    title,
  }));

  function card(count: number) {
    return (
      <ThemeProvider>
        <AnnouncementCard
          onClose={jest.fn()}
          message={{ wordingMode: "per-image", images: images.slice(0, count) }}
        />
      </ThemeProvider>
    );
  }

  await render(card(3));
  const pager = carousel();
  const scrollTo = ScrollView.prototype.scrollTo;
  const settle = (x: number) =>
    fireEvent(pager, "momentumScrollEnd", {
      nativeEvent: { contentOffset: { x }, layoutMeasurement: { width: 300 } },
    });
  const mountedImages = () =>
    screen.getAllByTestId("announcement-image", {
      includeHiddenElements: true,
    });
  await fireEvent(pager, "layout", { nativeEvent: { layout: { width: 300 } } });
  expect(mountedImages()).toHaveLength(2);
  await fireEvent(screen.getByTestId("announcement-image"), "display");
  await fireEvent.press(screen.getByLabelText("Image suivante"));
  expect(mountedImages()).toHaveLength(3);
  expect(scrollTo).toHaveBeenCalledWith({ x: 300, animated: true });
  await fireEvent.press(screen.getByLabelText("Image suivante"));
  expect(scrollTo).toHaveBeenCalledWith({ x: 600, animated: true });
  await settle(300);
  expect(screen.getByLabelText("Image 3 sur 3")).toBeVisible();
  expect(screen.getByText("Finale")).toBeVisible();
  expect(screen.getByLabelText("Image suivante")).toBeDisabled();

  await fireEvent(pager, "scrollBeginDrag");
  await settle(480); // Android cancels the arrow animation after the drag starts.
  await settle(300);
  expect(screen.getByLabelText("Image 2 sur 3")).toBeVisible();
  expect(screen.getByText("Ateliers")).toBeVisible();
  await fireEvent(pager, "layout", { nativeEvent: { layout: { width: 240 } } });
  await fireEvent(pager, "contentSizeChange", 720, 300);
  expect(scrollTo).toHaveBeenCalledWith({ x: 240, animated: false });

  await fireEvent.press(screen.getByLabelText("Image suivante"));
  expect(scrollTo).toHaveBeenCalledWith({ x: 480, animated: true });
  await screen.rerender(card(2));
  await fireEvent(pager, "contentSizeChange", 480, 300);
  expect(scrollTo).toHaveBeenCalledWith({ x: 0, animated: false });
  expect(screen.getByLabelText("Image 1 sur 2")).toBeVisible();
  expect(screen.getByRole("image")).toBeVisible();
  expect(screen.getByText("Stage")).toBeVisible();
  expect(screen.getByLabelText("Image précédente")).toBeDisabled();
  await fireEvent.press(screen.getByLabelText("Image suivante"));
  expect(screen.getByText("Ateliers")).toBeVisible();

  await screen.rerender(card(1));
  expect(screen.getByRole("image")).toBeVisible();
  expect(screen.queryByLabelText("Image suivante")).toBeNull();
  expect(screen.queryByLabelText("Image précédente")).toBeNull();
});

it("previews a title alone with an inert default dismissal", async () => {
  const close = jest.fn();
  await render(
    <ThemeProvider>
      <AnnouncementCard
        onClose={close}
        message={{
          wordingMode: "shared",
          title: "Les résultats",
          actionLabel: " ",
          images: [],
        }}
      />
    </ThemeProvider>,
  );
  expect(screen.getByRole("header", { name: "Les résultats" })).toBeVisible();
  expect(screen.queryByRole("image")).toBeNull();
  expect(screen.getByRole("button", { name: "Compris" })).toBeDisabled();
  await fireEvent.press(
    screen.getByRole("button", { name: "Fermer l’annonce" }),
  );
  expect(close).toHaveBeenCalledTimes(1);
});
