import { fireEvent, render, screen } from "@testing-library/react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AnnouncementCard } from "../components/announcement-card";

jest.mock("../api/reader", () => ({}));
jest.mock("../api/administration", () => ({
  useOperatorImage: ({ id }: { id: string }) => "file:///" + id + ".jpg",
}));

it("keeps the sponsor and disabled common action across slides even when the first image fails", async () => {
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
              text: "Le stage",
            },
            {
              id: "landscape",
              url: "/landscape",
              width: 1600,
              height: 900,
              text: "Les ateliers",
            },
          ],
        }}
      />
    </ThemeProvider>,
  );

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
  expect(screen.getByRole("image").parent).toHaveStyle({
    aspectRatio: 4 / 5,
    borderRadius: 0,
  });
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

it("returns to a visible slide when a refresh removes the current image", async () => {
  const images = ["Stage", "Ateliers", "Finale"].map((text) => ({
    id: text,
    url: "/" + text,
    width: 400,
    height: 500,
    text,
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
  await fireEvent.press(screen.getByLabelText("Image suivante"));
  await fireEvent.press(screen.getByLabelText("Image suivante"));
  expect(screen.getByText("Finale")).toBeVisible();

  await screen.rerender(card(2));
  expect(screen.getByLabelText("Image 1 sur 2")).toBeVisible();
  expect(screen.getByRole("image")).toBeVisible();
  expect(screen.getByText("Stage")).toBeVisible();
  expect(screen.getByLabelText("Image précédente")).toBeDisabled();
  await fireEvent.press(screen.getByLabelText("Image suivante"));
  expect(screen.getByText("Ateliers")).toBeVisible();
});

it("shows a text-only live message without a carousel or an external action", async () => {
  const close = jest.fn();
  await render(
    <ThemeProvider>
      <AnnouncementCard
        onClose={close}
        period="Le 13 juin · Paris"
        message={{ wordingMode: "shared", text: "Les résultats", images: [] }}
      />
    </ThemeProvider>,
  );
  expect(screen.getByText("Les résultats")).toBeOnTheScreen();
  expect(screen.queryByRole("image")).toBeNull();
  expect(screen.getAllByRole("button")).toHaveLength(1);
  await fireEvent.press(
    screen.getByRole("button", { name: "Fermer l’annonce" }),
  );
  expect(close).toHaveBeenCalledTimes(1);
});
