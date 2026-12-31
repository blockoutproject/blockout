import {
  act,
  fireEvent,
  render,
  screen,
  userEvent,
  within,
} from "@testing-library/react-native";
import { useState } from "react";
import { TextInput } from "react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { SportingMedia } from "../media";

// Assert visibility ordering at the native animation boundary. Device recordings cover the blend.
jest.mock("react-native-reanimated", () =>
  jest.requireActual("react-native-reanimated/mock"),
);

it("uses the neutral missing-image fallback even when a short name is available", async () => {
  // Given
  const identity = {
    name: "Association Sportive du Littoral",
    shortName: "ASL",
  };

  // When
  await render(
    <ThemeProvider>
      <SportingMedia identity={identity} />
    </ThemeProvider>,
  );

  // Then
  expect(
    screen.getByRole("image", { name: `Logo absent : ${identity.name}` }),
  ).toBeOnTheScreen();
  expect(screen.getByTestId("sporting-logo-fallback")).toBeVisible();
  expect(screen.queryByText("ASL")).not.toBeOnTheScreen();
});

it.each([
  { loading: true, error: false, label: "Chargement du logo", busy: true },
  { loading: false, error: true, label: "Logo indisponible", busy: false },
])(
  "announces $label without substituting the monogram",
  async ({ loading, error, label, busy }) => {
    // Given
    const identity = { name: "Volley des Rives", shortName: "VR" };

    // When
    await render(
      <ThemeProvider>
        <SportingMedia identity={identity} loading={loading} error={error} />
      </ThemeProvider>,
    );

    // Then
    expect(
      screen.getByRole("image", { name: `${label} : ${identity.name}`, busy }),
    ).toBeOnTheScreen();
    expect(screen.getByTestId("sporting-logo-fallback")).toBeVisible();
    expect(screen.queryByText("VR")).not.toBeOnTheScreen();
    if (error) {
      expect(screen.queryByText("Logo indisponible")).not.toBeOnTheScreen();
    }
  },
);

it("shows the ordinary fallback until the logo is displayed", async () => {
  // Given
  const identity = { name: "Volley des Rives" };
  await render(
    <ThemeProvider>
      <SportingMedia
        identity={identity}
        uri="https://api.example.invalid/logos/team.png"
      />
    </ThemeProvider>,
  );
  const slot = screen.getByRole("image", {
    name: `Logo : ${identity.name}`,
    busy: true,
  });
  const foreground = within(slot).getByTestId("sporting-logo-image");

  // When
  await fireEvent(foreground, "load", {
    nativeEvent: {
      source: { url: "https://api.example.invalid/logos/team.png" },
    },
  });

  // Then
  expect(
    screen.getByRole("image", { name: `Logo : ${identity.name}`, busy: true }),
  ).toBeOnTheScreen();
  expect(within(slot).getByTestId("sporting-logo-fallback")).toBeVisible();

  // When
  await fireEvent(foreground, "display");

  // Then
  expect(
    screen.getByRole("image", { name: `Logo : ${identity.name}`, busy: false }),
  ).toBeOnTheScreen();
  expect(screen.queryByTestId("sporting-logo-fallback")).not.toBeOnTheScreen();
});

it("keeps a displayed logo and announces that it is stale after a failed reread", async () => {
  // Given
  const identity = { name: "Volley des Rives" };
  const uri = "https://api.example.invalid/logos/team.png";
  const view = await render(<SportingMedia identity={identity} uri={uri} />, {
    wrapper: ThemeProvider,
  });
  await fireEvent(screen.getByTestId("sporting-logo-image"), "display");

  // When
  await view.rerender(<SportingMedia identity={identity} uri={uri} error />);

  // Then
  expect(
    screen.getByRole("image", {
      name: "Logo non actualisé : Volley des Rives",
      busy: false,
    }),
  ).toBeOnTheScreen();
  expect(screen.queryByTestId("sporting-logo-fallback")).not.toBeOnTheScreen();
});

it("retains a non-card media skeleton until a pending logo fails", async () => {
  // Given
  await render(
    <ThemeProvider>
      <SportingMedia
        identity={{ name: "Volley des Rives" }}
        uri="https://api.example.invalid/logos/team.png"
        pendingPlaceholder="skeleton"
      />
    </ThemeProvider>,
  );
  const slot = screen.getByRole("image", {
    name: "Logo : Volley des Rives",
    busy: true,
  });
  expect(
    within(slot).queryByTestId("sporting-logo-fallback"),
  ).not.toBeOnTheScreen();

  // When
  await fireEvent(within(slot).getByTestId("sporting-logo-image"), "error", {
    nativeEvent: { error: "Native decoder rejected the image" },
  });

  // Then
  const unavailable = screen.getByRole("image", {
    name: "Logo indisponible : Volley des Rives",
    busy: false,
  });
  expect(
    within(unavailable).getByTestId("sporting-logo-fallback"),
  ).toBeVisible();
});

it("retains caller content and ignores former events when an image source returns", async () => {
  // Given
  const identity = { name: "Volley des Rives" };
  const firstUri = "data:image/png;base64,Zmlyc3Q=";
  const replacementUri = "data:image/png;base64,c2Vjb25k";
  const user = userEvent.setup();

  /** Represents caller-owned input beside the media; replacing an image must not remount that content. */
  function CardDraft() {
    const [value, setValue] = useState("");
    return (
      <TextInput
        accessibilityLabel="Brouillon de la carte"
        value={value}
        onChangeText={setValue}
      />
    );
  }

  /** Keeps the real composition stable while only its native media source changes. */
  function Card({ uri }: Readonly<{ uri: string }>) {
    return (
      <ThemeProvider>
        <SportingMedia identity={identity} uri={uri} />
        <CardDraft />
      </ThemeProvider>
    );
  }

  const view = await render(<Card uri={firstUri} />);
  const firstSlot = screen.getByRole("image", {
    name: `Logo : ${identity.name}`,
  });
  const firstImage = within(firstSlot).getByTestId("sporting-logo-image");
  // Native callbacks may already be queued when a former image view is detached.
  const staleDisplay = firstImage.props.onDisplay;
  const staleError = firstImage.props.onError;
  await user.type(
    screen.getByLabelText("Brouillon de la carte"),
    "Texte conservé",
  );

  // When
  await view.rerender(<Card uri={replacementUri} />);
  const replacementSlot = screen.getByRole("image", {
    name: `Logo : ${identity.name}`,
  });
  await fireEvent(
    within(replacementSlot).getByTestId("sporting-logo-image"),
    "display",
  );
  await view.rerender(<Card uri={firstUri} />);
  await act(() => {
    staleDisplay();
    staleError({ nativeEvent: { error: "Detached image failure" } });
  });

  // Then
  const currentSlot = screen.getByRole("image", {
    name: `Logo : ${identity.name}`,
    busy: true,
  });
  expect(screen.queryByText("Logo indisponible")).not.toBeOnTheScreen();
  expect(
    within(currentSlot).getByTestId("sporting-logo-fallback"),
  ).toBeVisible();
  expect(screen.getByDisplayValue("Texte conservé")).toBeOnTheScreen();

  // When
  await fireEvent(
    within(currentSlot).getByTestId("sporting-logo-image"),
    "display",
  );

  // Then
  expect(
    screen.getByRole("image", { name: `Logo : ${identity.name}`, busy: false }),
  ).toBeOnTheScreen();
  expect(
    within(currentSlot).queryByTestId("sporting-logo-fallback"),
  ).toBeNull();
});
