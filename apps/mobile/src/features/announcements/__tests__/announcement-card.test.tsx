import { fireEvent, render, screen } from "@testing-library/react-native";
import { AccessibilityInfo, ScrollView } from "react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AnnouncementCard } from "../components/announcement-card";

jest.mock("../api/reader", () => ({}));
jest.mock("../api/administration", () => ({
  useOperatorImage: ({ id }: { id: string }) => "file:///" + id + ".jpg",
}));

function carousel() {
  return screen.container.queryAll((node) => node.props.pagingEnabled)[0];
}

it("keeps the sponsor and disabled common action across slides even when the first image fails", async () => {
  jest
    .mocked(AccessibilityInfo.isReduceMotionEnabled)
    .mockResolvedValueOnce(true);
  const close = jest.fn();
  await render(
    <ThemeProvider>
      <AnnouncementCard
        editor
        onClose={close}
        period="Le 13 juin · Paris"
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
  await fireEvent(screen.getByRole("image"), "error", {
    nativeEvent: { error: "Decode failed" },
  });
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
  expect(screen.getByRole("image").parent).toHaveStyle({ aspectRatio: 4 / 5 });
  expect(screen.getByText("Les ateliers")).toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "Image suivante" })).toBeDisabled();
  expect(screen.getByText("Sponsorisé par Club exemple")).toBeOnTheScreen();
  expect(screen.getByText("Tout le monde")).toBeOnTheScreen();
  expect(screen.getByText("Le 13 juin · Paris")).toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "En savoir plus" })).toBeDisabled();
  await fireEvent.press(
    screen.getByRole("button", { name: "Retour à l’éditeur" }),
  );
  expect(close).toHaveBeenCalledTimes(1);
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
          period="Le 13 juin · Paris"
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
  await fireEvent(pager, "layout", { nativeEvent: { layout: { width: 300 } } });
  await fireEvent.press(screen.getByLabelText("Image suivante"));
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
        period="Le 13 juin · Paris"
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
