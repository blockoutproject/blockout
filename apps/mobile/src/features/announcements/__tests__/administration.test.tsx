import { useLayoutEffect, type PropsWithChildren } from "react";
import { Alert } from "react-native";
import {
  QueryClientProvider,
  useQueryClient,
  type QueryClient,
} from "@tanstack/react-query";
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import { AccountSessionProvider } from "@/features/accounts/session/account-session-provider";
import { accountResponse } from "@/features/accounts/test-support/account-response";
import { AccountFeedbackProvider } from "@/features/accounts/test-support/account-feedback-provider";
import {
  credentialsFor,
  mockAuth0,
} from "@/features/accounts/test-support/native-auth0";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import {
  picker,
  pickedImage,
  preparedImage,
  renderedImage,
  resetNativeImages,
} from "@/features/support/test-support/native-images";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import { TECHNICAL_ERROR } from "@/shared/components/error-copy";
import { nativeAlertAction } from "@/shared/native/test-support/native-alert";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AnnouncementSettingsScreen } from "../screens/announcement-settings-screen";

jest.mock(
  "react-native-safe-area-context",
  () => jest.requireActual("react-native-safe-area-context/jest/mock").default,
);
jest.mock("react-native-keyboard-controller", () =>
  jest.requireActual("react-native-keyboard-controller/jest"),
);
jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
jest.mock("@/features/onboarding/initialize-v2-installation", () => ({
  initializeV2Installation: jest.fn(),
}));
jest.mock("react-native-auth0", () => {
  jest.requireActual("react-native").NativeModules.A0Auth0 = jest.requireActual(
    "@/features/accounts/test-support/native-auth0",
  ).mockAuth0;
  return jest.requireActual("react-native-auth0");
});
jest.mock("expo-router", () => ({
  ...jest.requireActual("expo-router"),
  useNavigation: () => ({ isFocused: () => true }),
  usePreventRemove: jest.fn(),
  useRouter: () => ({ canGoBack: () => true, back: jest.fn() }),
}));
jest.mock("expo/fetch", () => ({
  fetch: (url: RequestInfo | URL, options?: RequestInit) =>
    mockFetch(url, options),
}));
jest.mock("expo-image-picker", () => ({
  ...jest.requireActual("expo-image-picker"),
  ...jest.requireActual("@/features/support/test-support/native-images").picker,
}));
jest.mock(
  "expo-image-manipulator",
  () =>
    jest.requireActual("@/features/support/test-support/native-images")
      .manipulator,
);
jest.mock(
  "expo-file-system",
  () =>
    jest.requireActual("@/features/support/test-support/native-images")
      .nativeFileSystem,
);

const settingsPath = "/administration/announcements";
const publishBannerPath = settingsPath + "/banner/publications";
const liveId = "00000000-0000-4000-8000-000000000178";
const draft = "Les calendriers restent disponibles.";
const settings = {
  card: { publicationId: null },
  banner: { publicationId: liveId },
};
const account = accountResponse({
  permissions: { manageAnnouncements: true },
});
const mockFetch = jest.fn<
  Promise<Response>,
  [RequestInfo | URL, RequestInit?]
>();
const environment = { ...process.env };
let publicClient: QueryClient;
let privateClient: QueryClient | undefined;
let failSettings: boolean;
let reread: Promise<Response> | undefined;
let rejectAsStale: boolean;

beforeEach(() => {
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  resetNativeImages();
  publicClient = createQueryClient();
  privateClient = undefined;
  failSettings = false;
  reread = undefined;
  rejectAsStale = false;
  Object.assign(process.env, {
    EXPO_PUBLIC_AUTH0_DOMAIN: "identity.example.invalid",
    EXPO_PUBLIC_AUTH0_CLIENT_ID: "mobile-test",
    EXPO_PUBLIC_API_URL: "https://api.example.invalid",
  });
  jest.mocked(initializeV2Installation).mockResolvedValue();
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(true);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("auth0|operator"));
  mockAuth0.clearCredentials.mockReset().mockResolvedValue();
  mockFetch.mockReset().mockImplementation(async (url, options) => {
    const path = new URL(String(url)).pathname;
    if (path === "/accounts/me") {
      return Response.json(account);
    }
    if (path === "/application-access") {
      return Response.json(applicationAccessResponse());
    }
    if (path === settingsPath) {
      if (reread && writes().length > 0) {
        return reread;
      }
      return failSettings ? unavailable() : Response.json(settings);
    }
    if (path === publishBannerPath && options?.method === "POST") {
      return rejectAsStale
        ? problem(409, "stale-revision", "Conflict")
        : unavailable();
    }
    throw new Error(`Unexpected request: ${options?.method} ${path}`);
  });
});

afterEach(async () => {
  await cleanup();
  privateClient?.clear();
  publicClient.clear();
  process.env = { ...environment };
  jest.restoreAllMocks();
});

/** Leave settings retry to the explicit user action in these controlled scenarios. */
function PrivateQueries({ children }: Readonly<PropsWithChildren>) {
  const client = useQueryClient();
  useLayoutEffect(() => {
    privateClient = client;
    client.setQueryDefaults([], { retry: false });
    client.setMutationDefaults([], { gcTime: Infinity });
  }, [client]);
  return children;
}

function renderSettings() {
  return render(<AnnouncementSettingsScreen />, {
    wrapper: ({ children }) => (
      <QueryClientProvider client={publicClient}>
        <ThemeProvider>
          <ApplicationAccessProvider>
            <AccountSessionProvider>
              <PrivateQueries>
                <AccountFeedbackProvider>{children}</AccountFeedbackProvider>
              </PrivateQueries>
            </AccountSessionProvider>
          </ApplicationAccessProvider>
        </ThemeProvider>
      </QueryClientProvider>
    ),
  });
}

function unavailable() {
  return problem(503, "unavailable", "Unavailable");
}

function problem(status: number, type: string, title: string) {
  return new Response(
    JSON.stringify({
      type: `urn:blockout:problem:${type}`,
      title,
      status,
    }),
    {
      status,
      headers: { "Content-Type": "application/problem+json" },
    },
  );
}

function publications() {
  return mockFetch.mock.calls.filter(
    ([url, options]) =>
      new URL(String(url)).pathname === publishBannerPath &&
      options?.method === "POST",
  );
}

function writes() {
  return mockFetch.mock.calls.filter(([, options]) =>
    ["POST", "DELETE"].includes(String(options?.method)),
  );
}

async function enterBanner() {
  const user = userEvent.setup();
  await renderSettings();
  await user.press(await screen.findByText("Bandeau", { exact: true }));
  await user.type(screen.getByLabelText("Texte du bandeau"), draft);
  return user;
}

async function enterTwoPageCard() {
  const portrait = preparedImage("file:///cache/portrait.jpg", 32);
  const landscape = preparedImage("file:///cache/landscape.jpg", 48);
  renderedImage.saveAsync
    .mockResolvedValueOnce({ uri: portrait.uri, width: 900, height: 1200 })
    .mockResolvedValueOnce({ uri: landscape.uri, width: 1200, height: 900 });
  picker.launchImageLibraryAsync.mockResolvedValueOnce({
    canceled: false,
    assets: [pickedImage(1), pickedImage(2)],
  });
  const user = userEvent.setup();
  await renderSettings();
  await user.press(
    await screen.findByRole("button", { name: "Ajouter des visuels" }),
  );
  await fireEvent.changeText(
    await screen.findByLabelText("Texte alternatif du visuel 1"),
    "Affiche portrait",
  );
  await fireEvent.changeText(
    screen.getByLabelText("Texte alternatif du visuel 2"),
    "Affiche paysage",
  );
  return user;
}

it("previews the local banner draft without publishing it", async () => {
  const user = await enterBanner();

  await user.press(screen.getByRole("button", { name: "Aperçu" }));

  expect(await screen.findByText(draft)).toBeOnTheScreen();
  expect(writes()).toHaveLength(0);
  await user.press(screen.getByRole("button", { name: /fermer/i }));
  expect(screen.getByLabelText("Texte du bandeau")).toHaveDisplayValue(draft);
});

it.each([
  [false, TECHNICAL_ERROR],
  [true, "La publication a changé. Vérifiez son état, puis réessayez."],
])(
  "keeps the failed replacement draft editable while settings refresh (conflict: %s)",
  async (stale, feedback) => {
    const pending = Promise.withResolvers<Response>();
    reread = pending.promise;
    rejectAsStale = stale;
    const user = await enterBanner();

    await user.press(screen.getByRole("button", { name: "Remplacer" }));

    expect(Alert.alert).toHaveBeenCalledTimes(1);
    expect(writes()).toHaveLength(0);
    await act(async () => nativeAlertAction("Remplacer")());

    expect(await screen.findByText(feedback)).toBeOnTheScreen();
    expect(privateClient?.isFetching({ queryKey: [settingsPath] })).toBe(1);
    expect(screen.getByLabelText("Texte du bandeau")).toHaveDisplayValue(draft);
    expect(screen.getByRole("button", { name: /^retirer/i })).toBeEnabled();
    expect(publications()).toHaveLength(1);
    const body = publications()[0][1]?.body as FormData;
    const metadata = JSON.parse(await (body.get("metadata") as Blob).text());
    expect(metadata).toMatchObject({
      expectedPublicationId: liveId,
      banner: { text: draft },
    });
    expect(body.getAll("images")).toHaveLength(0);
    await act(() => pending.resolve(Response.json(settings)));
  },
);

it("keeps the mounted draft through a failed settings read and a read-only retry", async () => {
  const user = await enterBanner();
  failSettings = true;

  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  expect(
    await screen.findByRole("alert", { name: "Oups, une erreur est survenue" }),
  ).toBeOnTheScreen();
  expect(screen.queryByLabelText("Texte du bandeau")).not.toBeOnTheScreen();
  failSettings = false;
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  expect(await screen.findByDisplayValue(draft)).toBeOnTheScreen();
  await waitFor(() => expect(privateClient?.isFetching()).toBe(0));
  expect(writes()).toHaveLength(0);
});

it("explains that a card needs artwork before issuing a publish command", async () => {
  const user = userEvent.setup();
  await renderSettings();
  await screen.findByText("Carte", { exact: true });

  await user.press(screen.getByRole("button", { name: "Publier" }));

  expect(
    await screen.findByRole("alert", {
      name: /au moins (un|une) (visuel|image)|1 à 7 (visuels|images)/i,
    }),
  ).toBeOnTheScreen();
  expect(Alert.alert).not.toHaveBeenCalled();
  expect(writes()).toHaveLength(0);
});

it("asks for a new image description after replacing one prepared visual", async () => {
  const user = await enterTwoPageCard();
  await user.press(screen.getByRole("button", { name: "Texte par visuel" }));
  await fireEvent.changeText(
    screen.getByLabelText("Titre du visuel 1"),
    "Samedi",
  );
  picker.launchImageLibraryAsync.mockResolvedValueOnce({
    canceled: false,
    assets: [pickedImage(3)],
  });
  await user.press(
    screen.getByRole("button", { name: "Changer l’image : Visuel 1" }),
  );

  await waitFor(() =>
    expect(
      screen.getByLabelText("Texte alternatif du visuel 1"),
    ).toHaveDisplayValue(""),
  );
  expect(
    screen.getByLabelText("Texte alternatif du visuel 2"),
  ).toHaveDisplayValue("Affiche paysage");
  expect(screen.getByLabelText("Titre du visuel 1")).toHaveDisplayValue(
    "Samedi",
  );
  await user.press(screen.getByRole("button", { name: "Publier" }));
  expect(
    await screen.findByRole("alert", {
      name: "Décrivez le contenu du visuel.",
    }),
  ).toBeOnTheScreen();
  expect(writes()).toHaveLength(0);
});

it("previews both footer modes in the order of the prepared artwork", async () => {
  const user = await enterTwoPageCard();
  await fireEvent.changeText(screen.getByLabelText("Titre"), "Stage de volley");
  await fireEvent.changeText(screen.getByLabelText("Sous-texte"), "À Lyon");

  await user.press(screen.getByRole("button", { name: "Aperçu" }));
  const first = await screen.findByRole("adjustable", {
    name: "Affiche portrait",
  });
  expect(first).toHaveAccessibilityValue({ text: "Image 1 sur 2" });
  expect(
    screen.getByTestId("announcement-page-indicator", {
      includeHiddenElements: true,
    }).children,
  ).toHaveLength(2);
  await fireEvent(first, "accessibilityAction", {
    nativeEvent: { actionName: "increment" },
  });
  expect(
    screen.getByRole("adjustable", { name: "Affiche paysage" }),
  ).toHaveAccessibilityValue({ text: "Image 2 sur 2" });
  expect(
    screen.getByRole("header", { name: "Stage de volley" }),
  ).toBeOnTheScreen();
  expect(screen.getByText("À Lyon")).toBeOnTheScreen();
  await user.press(screen.getByRole("button", { name: "Fermer" }));

  await user.press(screen.getByRole("button", { name: "Texte par visuel" }));
  await fireEvent.changeText(
    screen.getByLabelText("Titre du visuel 1"),
    "Samedi",
  );
  await fireEvent.changeText(
    screen.getByLabelText("Sous-texte du visuel 1"),
    "Les débutants",
  );
  await fireEvent.changeText(
    screen.getByLabelText("Titre du visuel 2"),
    "Dimanche",
  );
  await user.press(screen.getByRole("button", { name: "Monter le visuel 2" }));
  await user.press(screen.getByRole("button", { name: "Aperçu" }));

  const reordered = await screen.findByRole("adjustable", {
    name: "Affiche paysage",
  });
  expect(reordered).toHaveAccessibilityValue({ text: "Image 1 sur 2" });
  expect(screen.getByRole("header", { name: "Dimanche" })).toBeOnTheScreen();
  expect(screen.queryByText("Les débutants")).not.toBeOnTheScreen();
  await fireEvent(reordered, "accessibilityAction", {
    nativeEvent: { actionName: "increment" },
  });
  expect(
    screen.getByRole("adjustable", { name: "Affiche portrait" }),
  ).toHaveAccessibilityValue({ text: "Image 2 sur 2" });
  expect(screen.getByRole("header", { name: "Samedi" })).toBeOnTheScreen();
  expect(screen.getByText("Les débutants")).toBeOnTheScreen();
  expect(writes()).toHaveLength(0);
});

it("publishes the reordered card and withdraws its acknowledgement without touching the banner", async () => {
  const previousCardId = "00000000-0000-4000-8000-000000000176";
  const acceptedId = "00000000-0000-4000-8000-000000000177";
  const publishCardPath = `${settingsPath}/card/publications`;
  const withdrawCardPath = `${publishCardPath}/${acceptedId}`;
  const pending = Promise.withResolvers<Response>();
  let cardId: string | null = previousCardId;
  const respond = mockFetch.getMockImplementation();
  if (!respond) {
    throw new Error("Missing settings fetch harness");
  }
  mockFetch.mockImplementation(async (url, options) => {
    const path = new URL(String(url)).pathname;
    if (path === settingsPath) {
      if (cardId === acceptedId) {
        return pending.promise;
      }
      return Response.json({ ...settings, card: { publicationId: cardId } });
    }
    if (path === publishCardPath && options?.method === "POST") {
      cardId = acceptedId;
      return Response.json({ publicationId: acceptedId });
    }
    if (path === withdrawCardPath && options?.method === "DELETE") {
      cardId = null;
      return new Response(null, { status: 204 });
    }
    return respond(url, options);
  });
  const user = await enterTwoPageCard();
  await user.press(screen.getByRole("button", { name: "Action" }));
  await user.press(screen.getByRole("radio", { name: "Lien externe" }));
  await fireEvent.changeText(
    screen.getByLabelText("Libellé de l’action"),
    "Découvrir",
  );
  await fireEvent.changeText(
    screen.getByLabelText("Adresse HTTPS"),
    "https://café.fr/été",
  );
  await user.press(screen.getByRole("button", { name: "Monter le visuel 2" }));
  await user.press(screen.getByRole("button", { name: "Remplacer" }));
  expect(writes()).toHaveLength(0);
  await act(async () => nativeAlertAction("Remplacer")());
  expect(await screen.findByText("Annonce publiée.")).toBeOnTheScreen();
  expect(privateClient?.isFetching({ queryKey: [settingsPath] })).toBe(1);

  const body = writes()[0][1]?.body as FormData;
  expect(JSON.parse(await (body.get("metadata") as Blob).text())).toEqual({
    expectedPublicationId: previousCardId,
    card: {
      textMode: "shared",
      action: {
        kind: "https",
        label: "Découvrir",
        url: "https://xn--caf-dma.fr/%C3%A9t%C3%A9",
      },
      pages: [{ altText: "Affiche paysage" }, { altText: "Affiche portrait" }],
    },
  });
  expect((body.getAll("images") as Blob[]).map(({ size }) => size)).toEqual([
    48, 32,
  ]);

  await user.press(screen.getByRole("button", { name: "Retirer" }));
  await act(async () => nativeAlertAction("Retirer")());
  expect(await screen.findByText("Aucune publication")).toBeOnTheScreen();
  await act(() => pending.resolve(Response.json(settings)));
  await user.press(screen.getByRole("button", { name: "Bandeau" }));
  expect(screen.getByRole("button", { name: "Remplacer" })).toBeEnabled();
  expect(
    writes().map(([url, options]) => [
      options?.method,
      new URL(String(url)).pathname,
    ]),
  ).toEqual([
    ["POST", publishCardPath],
    ["DELETE", withdrawCardPath],
  ]);
});
