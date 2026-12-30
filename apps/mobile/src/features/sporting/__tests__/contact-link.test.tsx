import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import {
  cleanup,
  act,
  render,
  screen,
  userEvent,
} from "@testing-library/react-native";
import { Linking } from "react-native";
import type { PropsWithChildren } from "react";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { ClubLocation } from "../components/club-location";
import { ContactLink } from "../components/contact-link";

function Providers({ children }: PropsWithChildren) {
  return (
    <ThemeProvider>
      <ActionFeedbackProvider scopeKey="test">
        {children}
      </ActionFeedbackProvider>
    </ThemeProvider>
  );
}

afterEach(async () => {
  await cleanup();
  jest.restoreAllMocks();
});

it("keeps a published contact readable without a usable destination", async () => {
  // Given
  const phone = "05 36 49 00 14 poste 2";

  // When
  await render(<ContactLink label="Téléphone" value={phone} />, {
    wrapper: Providers,
  });

  // Then
  expect(screen.getByText(phone)).toBeOnTheScreen();
  expect(
    screen.getByRole("text", { name: `Téléphone : ${phone}` }),
  ).toBeVisible();
  expect(screen.queryByRole("link")).toBeNull();
  expect(screen.queryByRole("button")).toBeNull();
});

it("keeps only the permitted address after a club point is withdrawn", async () => {
  // Given
  const opening = Promise.withResolvers<void>();
  jest.spyOn(Linking, "openURL").mockReturnValueOnce(opening.promise);
  const detail = {
    club: { id: "00000000-0000-4000-8000-000000000001", name: "Volley" },
    contacts: { address: "12 rue des Deux Rives" },
    seasons: [],
  };
  const location = { latitude: 46.32, longitude: -0.46, label: "Niort" };
  const view = await render(<ClubLocation detail={{ ...detail, location }} />, {
    wrapper: Providers,
  });
  expect(screen.getByLabelText("Localisation du club : Niort")).toBeVisible();

  // When
  await userEvent.press(screen.getByRole("link", { name: "Ouvrir la carte" }));
  await view.rerender(<ClubLocation detail={detail} />);
  await act(async () => opening.reject(new Error("Native opening rejected")));

  // Then
  expect(screen.getByText(detail.contacts.address)).toBeVisible();
  expect(screen.queryByText("Niort")).toBeNull();
  expect(screen.queryByTestId("native-map-boundary")).toBeNull();
  expect(screen.queryByRole("link")).toBeNull();
  expect(screen.queryByRole("alert")).toBeNull();
});

it("does not carry a late opening failure across destination changes, including a return to the original link", async () => {
  // Given
  const opening = Promise.withResolvers<void>();
  jest.spyOn(Linking, "openURL").mockReturnValueOnce(opening.promise);
  const user = userEvent.setup();
  const view = await render(
    <ContactLink
      label="Site"
      value="Club A"
      destination="https://a.example.invalid"
    />,
    { wrapper: Providers },
  );
  await user.press(screen.getByRole("link", { name: "Site : Club A" }));

  // When
  await view.rerender(
    <ContactLink
      label="Site"
      value="Club B"
      destination="https://b.example.invalid"
    />,
  );
  await act(async () => opening.reject(new Error("Native opening rejected")));
  await view.rerender(
    <ContactLink
      label="Site"
      value="Club A"
      destination="https://a.example.invalid"
    />,
  );

  // Then
  expect(screen.getByRole("link", { name: "Site : Club A" })).toBeOnTheScreen();
  expect(jest.mocked(Linking.openURL).mock.calls).toEqual([
    ["https://a.example.invalid"],
  ]);
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
});

it.each([
  { label: "Site", value: "Club A", name: "Site : Club A", external: false },
  {
    label: "Calendrier officiel",
    value: undefined,
    name: "Calendrier officiel",
    external: true,
  },
])(
  "keeps $name unavailable until native opening completes",
  async ({ label, value, name, external }) => {
    // Given
    const opening = Promise.withResolvers<void>();
    const open = jest
      .spyOn(Linking, "openURL")
      .mockReturnValueOnce(opening.promise)
      .mockResolvedValue(undefined);
    const user = userEvent.setup();
    await render(
      <ContactLink
        label={label}
        value={value}
        destination="https://a.example.invalid"
        external={external}
      />,
      { wrapper: Providers },
    );

    // When
    await user.press(screen.getByRole("link", { name }));
    await user.press(
      screen.getByRole("link", {
        name,
        disabled: true,
        busy: true,
      }),
    );

    // Then
    expect(open).toHaveBeenCalledTimes(1);
    await act(async () => opening.resolve());
    await user.press(
      screen.getByRole("link", {
        name,
        disabled: false,
        busy: false,
      }),
    );
    expect(open).toHaveBeenCalledTimes(2);
  },
);
