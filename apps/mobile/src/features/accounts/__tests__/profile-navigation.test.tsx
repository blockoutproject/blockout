import { useLayoutEffect, type PropsWithChildren, type ReactNode } from "react";
import { useQueryClient, QueryClientProvider } from "@tanstack/react-query";
import {
  TECHNICAL_ERROR,
  TECHNICAL_ERROR_TITLE,
} from "@/shared/components/error-copy";
import { accountResponse } from "../test-support/account-response";
import * as nativePreview from "@/shared/api/binary-image-preview";
import { AccountFeedbackProvider } from "../test-support/account-feedback-provider";
import { applicationAccessResponse as mockApplicationAccessResponse } from "@/shared/api/test-support/application-access";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import {
  act,
  cleanup,
  fireEvent,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import { Alert, Linking, Pressable, Text } from "react-native";
import { CredentialsManagerErrorCodes } from "react-native-auth0";
import { nativeAlertAction } from "@/shared/native/test-support/native-alert";
import { Stack, router } from "expo-router";
import { SupportProvider, useSupportAccess } from "@/features/support";
import TabsLayout from "@/app/(ordinary)/(tabs)/_layout";
import SharedTabLayout, {
  unstable_settings as sharedTabSettings,
} from "@/app/(ordinary)/(tabs)/(discovery,following,home,profile)/_layout";
import HomeLayout, {
  unstable_settings as homeStackSettings,
} from "@/app/(ordinary)/(tabs)/(home)/(personal)/_layout";
import ProfileLayout, {
  unstable_settings as profileStackSettings,
} from "@/app/(ordinary)/(tabs)/(profile)/profile/_layout";
import { renderRouter, testRouter } from "expo-router/testing-library";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { AccountSessionProvider } from "../session/account-session-provider";
import { SignInScreen } from "../screens/sign-in-screen";
import { ProfileScreen } from "../screens/profile-screen";
import { ProfileEditScreen } from "../screens/profile-edit-screen";
import { EraseAccountScreen } from "../screens/erase-account-screen";
import { credentialsFor, mockAuth0 } from "../test-support/native-auth0";
import { ProProvider } from "@/features/pro";
import { ProEntry } from "@/features/pro/presentation";
import { AdvertisingChoicesEntry } from "@/features/privacy/components/advertising-choices-entry";
import * as proSessionModule from "@/features/pro/pro-session";
import { prepareProNativeIO } from "@/features/pro/test-support/pro-harness";

// Route history, account ownership and HTTP decoding remain real; only native/network I/O is controlled.
jest.mock("react-native-keyboard-controller", () =>
  jest.requireActual("react-native-keyboard-controller/jest"),
);
jest.mock("@/features/onboarding/initialize-v2-installation", () => ({
  initializeV2Installation: jest.fn(),
}));
jest.mock("react-native-auth0", () => {
  jest.requireActual("react-native").NativeModules.A0Auth0 = jest.requireActual(
    "../test-support/native-auth0",
  ).mockAuth0;
  return jest.requireActual("react-native-auth0");
});
jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
jest.mock("expo-application", () => ({ nativeApplicationVersion: "2.9.3" }));
jest.mock("expo-constants", () => ({
  __esModule: true,
  default: {
    expoConfig: { extra: { revenueCat: { iosApiKey: "test_public" } } },
  },
}));
jest.mock("react-native-purchases", () => ({
  __esModule: true,
  default: jest.requireActual("@/features/pro/test-support/native-purchases")
    .mockPurchases,
}));
jest.mock("expo/fetch", () => ({
  fetch: (url: RequestInfo | URL, request?: RequestInit) =>
    String(url).endsWith("/application-access")
      ? Promise.resolve(Response.json(mockApplicationAccessResponse()))
      : mockFetch(url, request),
}));

const mockFetch = jest.fn<
  Promise<Response>,
  [RequestInfo | URL, RequestInit?]
>();
let publicClient = createQueryClient();
let client = publicClient;
const previousEnvironment = {
  EXPO_PUBLIC_API_URL: process.env.EXPO_PUBLIC_API_URL,
  EXPO_PUBLIC_AUTH0_DOMAIN: process.env.EXPO_PUBLIC_AUTH0_DOMAIN,
  EXPO_PUBLIC_AUTH0_CLIENT_ID: process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID,
  EXPO_PUBLIC_AUTH0_AUDIENCE: process.env.EXPO_PUBLIC_AUTH0_AUDIENCE,
  EXPO_PUBLIC_INSTAGRAM_URL: process.env.EXPO_PUBLIC_INSTAGRAM_URL,
};
const account = accountResponse({
  accountId: "00000000-0000-4000-8000-000000000569",
  username: "Original",
  email: "profile@example.invalid",
});

beforeEach(() => {
  jest.replaceProperty(
    proSessionModule,
    "proSession",
    proSessionModule.createProSession(),
  );
  prepareProNativeIO();
  publicClient = createQueryClient();
  client = publicClient;
  Object.assign(process.env, {
    EXPO_PUBLIC_API_URL: "https://api.example.invalid",
    EXPO_PUBLIC_AUTH0_DOMAIN: "identity.example.invalid",
    EXPO_PUBLIC_AUTH0_CLIENT_ID: "mobile-test",
    EXPO_PUBLIC_AUTH0_AUDIENCE: "mobile-audience",
  });
  jest.mocked(initializeV2Installation).mockReset().mockResolvedValue();
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(true);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("auth0|one"));
  mockAuth0.clearCredentials.mockReset().mockResolvedValue();
  mockAuth0.saveCredentials.mockReset().mockResolvedValue();
  mockAuth0.webAuth.mockReset().mockResolvedValue(credentialsFor("auth0|one"));
  mockFetch.mockReset().mockImplementation(async () => Response.json(account));
});

afterEach(async () => {
  await cleanup();
  client.clear();
  publicClient.clear();
  Object.assign(process.env, previousEnvironment);
  jest.restoreAllMocks();
});

/** F10 navigation probe observes the actual safe origin and pops its route without owning profile state. */
function SupportProbe() {
  const { origin } = useSupportAccess();
  return (
    <>
      <Text>Assistance ouverte</Text>
      {origin && <Text>{`Origine : ${origin.screen}`}</Text>}
      <Pressable
        accessibilityRole="button"
        accessibilityLabel="Fermer l’assistance"
        onPress={() => router.back()}
      >
        <Text>Fermer l’assistance</Text>
      </Pressable>
    </>
  );
}

/** Uses real Router history and shared providers, with installation-specific privacy choices supplied by the caller. */
async function openProfile(
  initialUrl = "/profile",
  advertisingChoices?: ReactNode,
) {
  await renderRouter(
    {
      _layout: () => (
        <AccountSessionProvider>
          <PrivateQueries>
            <ProProvider>
              <AccountFeedbackProvider>
                <SupportProvider>
                  <Stack
                    screenOptions={{ headerShown: false, animation: "none" }}
                  />
                </SupportProvider>
              </AccountFeedbackProvider>
            </ProProvider>
          </PrivateQueries>
        </AccountSessionProvider>
      ),
      "(ordinary)/_layout": () => (
        <Stack screenOptions={{ headerShown: false, animation: "none" }} />
      ),
      "(ordinary)/(tabs)/_layout": TabsLayout,
      "(ordinary)/(tabs)/(discovery,following,home,profile)/_layout": {
        default: SharedTabLayout,
        unstable_settings: sharedTabSettings,
      },
      "(ordinary)/(tabs)/(home)/(personal)/_layout": {
        default: HomeLayout,
        unstable_settings: homeStackSettings,
      },
      "(ordinary)/(tabs)/(home)/(personal)/index": () => (
        <Text>Accueil ouvert</Text>
      ),
      "(ordinary)/(tabs)/(following)/following": () => (
        <Text>Following destination</Text>
      ),
      "(ordinary)/(tabs)/(profile)/profile/_layout": {
        default: ProfileLayout,
        unstable_settings: profileStackSettings,
      },
      "(ordinary)/(tabs)/(profile)/profile/index": () => (
        <ProfileScreen
          admitted
          proEntry={<ProEntry />}
          advertisingChoices={advertisingChoices}
        />
      ),
      "(ordinary)/(tabs)/(profile)/profile/(forms)/edit": () => (
        <ProfileEditScreen admitted />
      ),
      "(ordinary)/(tabs)/(profile)/profile/(forms)/erase": () => (
        <EraseAccountScreen admitted />
      ),
      "(ordinary)/(tabs)/(discovery)/search": () => (
        <Text>Recherche ouverte</Text>
      ),
      "sign-in": () => <SignInScreen admitted />,
      support: SupportProbe,
    },
    {
      initialUrl,
      wrapper: ({ children }) => (
        <QueryClientProvider client={publicClient}>
          <ThemeProvider>
            <ApplicationAccessProvider>{children}</ApplicationAccessProvider>
          </ThemeProvider>
        </QueryClientProvider>
      ),
    },
  );
}

it("opens the profile overview without mounting its editor", async () => {
  // Given
  await openProfile();

  // When
  await screen.findByText(account.username);

  // Then
  expect(screen.getByRole("header", { name: "Mon profil" })).toBeOnTheScreen();
  expect(screen.queryByRole("button", { name: "Retour" })).toBeNull();
  expect(
    screen.getByRole("button", { name: "Modifier mon profil" }),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Supprimer mon compte" }),
  ).toBeEnabled();
  expect(screen.queryByLabelText("Pseudo")).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Continuer en tant qu’invité" }),
  ).not.toBeOnTheScreen();
});

it("keeps the guest Instagram shortcut available without an installed version and opens it once", async () => {
  // Given
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  jest.replaceProperty(
    jest.requireMock("expo-application"),
    "nativeApplicationVersion",
    null,
  );
  process.env.EXPO_PUBLIC_INSTAGRAM_URL =
    "https://www.instagram.com/blockoutproject/";
  const handoff = Promise.withResolvers<void>();
  const opening = jest
    .spyOn(Linking, "openURL")
    .mockReturnValue(handoff.promise);
  const user = userEvent.setup();
  await openProfile();

  // When
  const link = await screen.findByRole("link", { name: "Instagram" });
  const sections = [
    "Mon compte",
    "Aide",
    "Réseaux sociaux",
    "Informations légales",
  ];
  const headings = screen.getAllByRole("header", {
    name: new RegExp(sections.join("|")),
  });
  sections.forEach((title, index) =>
    expect(headings[index]).toHaveTextContent(title),
  );
  await user.press(link);
  await user.press(link);

  // Then
  expect(opening).toHaveBeenCalledTimes(1);
  expect(opening).toHaveBeenCalledWith(
    "https://www.instagram.com/blockoutproject/",
  );
  expect(link).not.toBeBusy();
  expect(screen.queryByText(/^V\d/)).toBeNull();
  await act(() => handoff.resolve());
});

it.each([
  "",
  "http://www.instagram.com/blockoutproject/",
  "https://instagram.com.example.invalid/blockoutproject/",
  "https://www.instagram.com/another-profile/",
])(
  "keeps only the installed version for invalid Instagram configuration %s",
  async (destination) => {
    // Given
    process.env.EXPO_PUBLIC_INSTAGRAM_URL = destination;

    // When
    await openProfile();
    await screen.findByText(account.username);

    // Then
    expect(screen.getByText("V2.9.3")).toBeOnTheScreen();
    expect(screen.queryByLabelText("Instagram")).toBeNull();
    expect(screen.queryByText("Réseaux sociaux")).toBeNull();
  },
);

it("opens and cancels the separate editor without ending the account session", async () => {
  // Given
  const user = userEvent.setup();
  await openProfile();
  await screen.findByText(account.username);

  // When
  await user.press(screen.getByRole("button", { name: "Modifier mon profil" }));

  // Then
  expect(screen).toHavePathname("/profile/edit");
  expect(await screen.findByDisplayValue(account.username)).toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Se déconnecter" }),
  ).not.toBeOnTheScreen();

  // When
  await user.press(screen.getByRole("button", { name: "Annuler" }));

  // Then
  expect(screen).toHavePathname("/profile");
  expect(
    await screen.findByRole("header", { name: "Mon profil" }),
  ).toBeOnTheScreen();
  expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();
  expect(
    mockFetch.mock.calls.every(([, request]) => request?.method === "GET"),
  ).toBe(true);
});

it("keeps the owner's photo available across overview and editor without another download", async () => {
  // Given
  const png = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]);
  jest
    .spyOn(nativePreview, "binaryImagePreview")
    .mockResolvedValue("data:image/png;base64,accepted");
  const user = userEvent.setup();
  mockFetch.mockImplementation(async (url) =>
    String(url).endsWith("/photo")
      ? new Response(png, { headers: { "Content-Type": "image/png" } })
      : Response.json({ ...account, hasPhoto: true }),
  );

  await openProfile();
  expect(
    await screen.findByRole("image", { name: "Photo de profil" }),
  ).toHaveProp("cachePolicy", "none");

  // When
  await user.press(screen.getByRole("button", { name: "Modifier mon profil" }));
  await screen.findByRole("image", { name: "Miniature : Photo de profil" });
  await user.press(screen.getByRole("button", { name: "Annuler" }));
  await screen.findByRole("image", { name: "Photo de profil" });

  // Then
  expect(
    mockFetch.mock.calls.filter(([url]) => String(url).endsWith("/photo")),
  ).toHaveLength(1);
});

it("keeps dirty-exit protection through a required-read card and restores the draft before explicit abandonment", async () => {
  // Given
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await openProfile();
  await user.press(
    await screen.findByRole("button", { name: "Modifier mon profil" }),
  );
  await screen.findByDisplayValue(account.username);
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Unsaved");
  mockFetch.mockRejectedValue(new TypeError("Account refresh unavailable"));
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });

  // When
  await user.press(screen.getByRole("button", { name: "Retour" }));

  // Then
  expect(Alert.alert).toHaveBeenCalledTimes(1);
  expect(screen).toHavePathname("/profile/edit");
  expect(screen.queryByLabelText("Pseudo")).not.toBeOnTheScreen();

  // When
  await act(() => nativeAlertAction("Continuer la saisie")());

  // Then
  expect(screen).toHavePathname("/profile/edit");
  expect(
    screen.getByRole("alert", { name: "Oups, une erreur est survenue" }),
  ).toBeOnTheScreen();

  // When: safe Retry restores the retained draft, without dismissing the dirty owner.
  mockFetch.mockResolvedValue(Response.json(account));
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(await screen.findByDisplayValue("Unsaved")).toBeOnTheScreen();

  // When
  await user.press(screen.getByRole("button", { name: "Annuler" }));
  await act(() => nativeAlertAction("Abandonner")());

  // Then
  expect(screen).toHavePathname("/profile");
  expect(Alert.alert).toHaveBeenCalledTimes(2);
  expect(screen.getByText(account.username)).toBeOnTheScreen();
  expect(screen.queryByDisplayValue("Unsaved")).not.toBeOnTheScreen();
  expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();
});

it("confirms an acknowledged save on the overview even when its account read fails", async () => {
  // Given: the real Router closes the editor on ACK; only the following account GET fails.
  const user = userEvent.setup();
  await openProfile();
  await user.press(
    await screen.findByRole("button", { name: "Modifier mon profil" }),
  );
  await user.clear(await screen.findByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Confirmed");
  let accepted = false;
  mockFetch.mockImplementation(async (_url, request) => {
    if (request?.method === "PATCH") {
      accepted = true;
      return Response.json({ ...account, username: "Confirmed" });
    }
    return accepted
      ? new Response(null, { status: 503 })
      : Response.json(account);
  });

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then: failed reading does not turn the acknowledged write into failure or reopen its form.
  await waitFor(() => expect(screen).toHavePathname("/profile"));
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(
    screen.getByRole("alert", { name: "Profil enregistré." }),
  ).toBeOnTheScreen();
  expect(screen.queryByText(TECHNICAL_ERROR)).not.toBeOnTheScreen();
  expect(screen.queryByLabelText("Pseudo")).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([, request]) => request?.method === "PATCH"),
  ).toHaveLength(1);

  // When: ordinary safe Retry restores the confirmed profile.
  mockFetch.mockResolvedValue(
    Response.json({ ...account, username: "Confirmed" }),
  );
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(await screen.findByText("Confirmed")).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([, request]) => request?.method === "PATCH"),
  ).toHaveLength(1);
});

it("uses the contextual shared sign-in invitation for a guest editor", async () => {
  // Given
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  const user = userEvent.setup();

  // When
  await openProfile("/profile/edit");

  // Then
  expect(
    await screen.findByText("Connectez-vous pour modifier votre profil."),
  ).toBeOnTheScreen();
  expect(screen.queryByLabelText("Pseudo")).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Réessayer" }),
  ).not.toBeOnTheScreen();

  // When
  await user.press(screen.getByRole("button", { name: "Se connecter" }));

  // Then
  expect(await screen.findByLabelText("Pseudo")).toBeOnTheScreen();
  expect(screen).toHavePathname("/profile/edit");
  expect(mockAuth0.webAuth).toHaveBeenCalledTimes(1);
});

it("creates a canonically absent account only from the editor's explicit illustrated action", async () => {
  // Given
  const creation = Promise.withResolvers<Response>();
  let created = false;
  mockFetch.mockImplementation(async (_url, request) => {
    if (request?.method === "POST") {
      const response = await creation.promise;
      created = true;
      return response;
    }
    return created
      ? Response.json(account)
      : Response.json(
          {
            type: "urn:blockout:problem:not-found",
            title: "Not found",
            status: 404,
          },
          {
            status: 404,
            headers: { "Content-Type": "application/problem+json" },
          },
        );
  });
  const user = userEvent.setup();
  await openProfile("/profile/edit");
  const create = await screen.findByRole("button", {
    name: "Créer mon compte",
  });
  expect(
    screen.getByText("Votre compte n’est pas disponible."),
  ).toBeOnTheScreen();
  expect(screen.queryByLabelText("Pseudo")).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.every(([, request]) => request?.method !== "POST"),
  ).toBe(true);

  // When
  await user.press(create);

  // Then
  expect(
    screen.getByRole("button", { name: "Créer mon compte", busy: true }),
  ).toBeDisabled();
  expect(
    screen.queryByRole("alert", { name: "Votre compte est prêt." }),
  ).not.toBeOnTheScreen();

  // When
  await act(() => creation.resolve(Response.json(account)));

  // Then
  expect(await screen.findByDisplayValue(account.username)).toBeOnTheScreen();
  expect(
    screen.getByRole("alert", { name: "Votre compte est prêt." }),
  ).toBeOnTheScreen();
  expect(screen).toHavePathname("/profile/edit");
  expect(
    mockFetch.mock.calls.filter(([, request]) => request?.method === "POST"),
  ).toHaveLength(1);
  expect(mockAuth0.webAuth).not.toHaveBeenCalled();
});

it("keeps a refused draft and closes only its editor when the explicit retry succeeds under support", async () => {
  // Given
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await openProfile();
  await user.press(
    await screen.findByRole("button", { name: "Modifier mon profil" }),
  );
  await screen.findByDisplayValue(account.username);
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Chosen");
  mockFetch.mockImplementation(async (_url, request) =>
    request?.method === "PATCH"
      ? new Response(
          JSON.stringify({
            type: "urn:blockout:problem:username-unavailable",
            title: "Conflict",
            status: 409,
          }),
          {
            status: 409,
            headers: { "Content-Type": "application/problem+json" },
          },
        )
      : Response.json(account),
  );

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  expect(
    await screen.findByText("Ce pseudo est déjà utilisé."),
  ).toBeOnTheScreen();
  expect(screen).toHavePathname("/profile/edit");
  expect(screen.getByDisplayValue("Chosen")).toBeOnTheScreen();
  expect(
    screen.queryByRole("alert", { name: "Profil enregistré." }),
  ).toBeNull();
  expect(
    mockFetch.mock.calls.filter(([, request]) => request?.method === "PATCH"),
  ).toHaveLength(1);

  // Given
  const response = Promise.withResolvers<Response>();
  try {
    mockFetch.mockImplementation(async (_url, request) =>
      request?.method === "PATCH" ? response.promise : Response.json(account),
    );

    // When
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));
    await screen.findByRole("button", { name: "Enregistrer", busy: true });

    // Then
    expect(screen).toHavePathname("/profile/edit");
    expect(screen.getByRole("button", { name: "Annuler" })).toBeDisabled();

    // When support covers the editor before the acknowledgement.
    await act(() => router.push("/support"));
    await screen.findByText("Assistance ouverte");
    mockFetch.mockImplementation(async () =>
      Response.json({ ...account, username: "Chosen" }),
    );
    await act(() =>
      response.resolve(Response.json({ ...account, username: "Chosen" })),
    );

    // Then
    await screen.findByRole("alert", { name: "Profil enregistré." });
    expect(screen).toHavePathname("/support");
    await user.press(
      screen.getByRole("button", { name: "Fermer l’assistance" }),
    );
    await waitFor(() => expect(screen).toHavePathname("/profile"));
    expect(await screen.findByText("Chosen")).toBeOnTheScreen();
    expect(Alert.alert).not.toHaveBeenCalled();
    expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();
    expect(
      mockFetch.mock.calls.filter(([, request]) => request?.method === "PATCH"),
    ).toHaveLength(2);
  } finally {
    // Settle this controlled transport even when a regression assertion fails before acknowledgement.
    await act(() => response.resolve(Response.json(account)));
  }
});

it("closes only the saved profile when another editor covers it in the same stack", async () => {
  // Given
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await openProfile("/profile/edit");
  await user.type(await screen.findByLabelText("Pseudo"), "A");
  const receipt = Promise.withResolvers<Response>();
  mockFetch.mockImplementation(async (_url, request) =>
    request?.method === "PATCH" ? receipt.promise : Response.json(account),
  );
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));
  await screen.findByRole("button", { name: "Enregistrer", busy: true });

  // When
  await act(() => router.push("/profile/edit"));
  await user.type(await screen.findByLabelText("Pseudo"), "B");
  const accepted = { ...account, username: "OriginalA" };
  mockFetch.mockImplementation(async () => Response.json(accepted));
  await act(() => receipt.resolve(Response.json(accepted)));
  await screen.findByRole("alert", { name: "Profil enregistré." });

  // Then
  expect(Alert.alert).not.toHaveBeenCalled();
  expect(screen.getByLabelText("Pseudo")).toHaveDisplayValue("OriginalB");
  await act(() => router.back());
  await act(nativeAlertAction("Abandonner"));
  expect(screen).toHavePathname("/profile");
});

it("offers sign-in and independent public links to a guest without profile-editing commands", async () => {
  // Given
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  const user = userEvent.setup();
  await openProfile();

  // When
  const signIn = await screen.findByRole("button", { name: "Se connecter" });

  // Then
  expect(
    screen.getByRole("link", { name: "Politique de confidentialité" }),
  ).toBeEnabled();
  expect(
    screen.queryByRole("button", { name: "Modifier mon profil" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Se déconnecter" }),
  ).not.toBeOnTheScreen();
  expect(mockAuth0.webAuth).not.toHaveBeenCalled();

  // When
  await user.press(signIn);

  // Then
  expect(await screen.findByText("Original")).toBeOnTheScreen();
  expect(screen).toHavePathname("/profile");
  expect(mockAuth0.webAuth).toHaveBeenCalledTimes(1);
});

function expectGuestNavigation() {
  expect(
    screen.getByRole("button", { name: "Profil", selected: true }),
  ).toBeVisible();
  expect(
    screen.getByRole("button", { name: "Rechercher", selected: false }),
  ).toBeVisible();
  expect(
    screen.queryAllByRole("button", { name: /^(Accueil|Suivis)$/ }),
  ).toHaveLength(0);
}

it.each([
  {
    name: "native cancellation",
    code: "a0.session.user_cancelled",
    showsError: false,
  },
  { name: "a native failure", code: "a0.network_error", showsError: true },
])(
  "keeps guest navigation during sign-in and the Profile invitation after $name",
  async ({ code, showsError }) => {
    // Given
    mockAuth0.hasValidCredentials.mockResolvedValue(false);
    const authorization = Promise.withResolvers<never>();
    mockAuth0.webAuth.mockReturnValueOnce(authorization.promise);
    const user = userEvent.setup();
    await openProfile();
    const signIn = await screen.findByRole("button", { name: "Se connecter" });
    expectGuestNavigation();

    // When
    await user.press(signIn);
    await waitFor(() => expect(mockAuth0.webAuth).toHaveBeenCalledTimes(1));

    try {
      // Then
      await screen.findByRole("button", { name: "Se connecter", busy: true });
      expectGuestNavigation();
    } finally {
      // When
      await act(() =>
        authorization.reject({ code, message: "Private provider detail" }),
      );
    }

    // Then
    await screen.findByRole("button", {
      name: "Se connecter",
      disabled: false,
    });
    expectGuestNavigation();
    expect(screen).toHavePathname("/profile");
    expect(screen.getByText("Vos équipes, à vos côtés.")).toBeOnTheScreen();
    expect(screen.queryByText("Vos suivis réunis au même endroit")).toBeNull();
    if (showsError) {
      expect(
        await screen.findByRole("alert", { name: `${TECHNICAL_ERROR_TITLE}.` }),
      ).toBeOnTheScreen();
    } else {
      expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
    }
    expect(screen.queryByText("Private provider detail")).not.toBeOnTheScreen();
    expect(
      mockFetch.mock.calls.filter(([, request]) => request?.method === "POST"),
    ).toHaveLength(0);

    // When: another route opens ordinary Login.
    await act(() => router.push("/sign-in"));

    // Then
    expect(
      await screen.findByRole("button", {
        name: "Continuer en tant qu’invité",
      }),
    ).toBeOnTheScreen();
    expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
    expect(mockAuth0.webAuth).toHaveBeenCalledTimes(1);
  },
);

it("keeps the Profile invitation after failed establishment even when the native subject changed", async () => {
  // Given
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  mockFetch.mockImplementation(async (_, request) =>
    request?.method === "POST"
      ? Response.json(
          { status: 422, code: "provider-email-unavailable" },
          { status: 422 },
        )
      : Response.json(account),
  );
  const user = userEvent.setup();
  await openProfile();

  // When
  await user.press(await screen.findByRole("button", { name: "Se connecter" }));

  // Then
  expect(
    await screen.findByRole("alert", { name: `${TECHNICAL_ERROR_TITLE}.` }),
  ).toBeOnTheScreen();
  expect(screen).toHavePathname("/profile");
  expect(screen.getByRole("button", { name: "Se connecter" })).toBeEnabled();
  expect(
    screen.queryByRole("button", { name: "Modifier mon profil" }),
  ).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([, request]) => request?.method === "POST"),
  ).toHaveLength(1);
});

it("opens the guest overview on the first Profile tab press after erasure", async () => {
  // Given
  mockFetch.mockImplementation(async (_, request) =>
    request?.method === "DELETE"
      ? new Response(null, { status: 204 })
      : Response.json(account),
  );
  mockAuth0.clearCredentials.mockRejectedValueOnce({
    code: CredentialsManagerErrorCodes.STORE_FAILED,
    message: "Storage unavailable",
  });
  const user = userEvent.setup();
  await openProfile("/search");
  await screen.findByText("Recherche ouverte");
  await user.press(screen.getByRole("button", { name: "Profil" }));
  await user.press(
    await screen.findByRole("button", { name: "Supprimer mon compte" }),
  );
  await user.press(await screen.findByRole("checkbox"));
  await user.press(
    screen.getByRole("button", { name: "Supprimer mon compte" }),
  );
  await user.press(await screen.findByRole("button", { name: "Réessayer" }));
  await waitFor(() => expect(screen).toHavePathname("/search"));

  // When
  await user.press(screen.getByRole("button", { name: "Profil" }));

  // Then
  await waitFor(() => expect(screen).toHavePathname("/profile"));
  expect(screen.getByRole("header", { name: "Mon profil" })).toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Se connecter" }),
  ).toBeOnTheScreen();
});

it("keeps the dirty editor without main navigation when Back is refused", async () => {
  // Given
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await openProfile("/profile/edit");
  await user.clear(await screen.findByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Retained");

  // When
  await act(() => router.back());
  await act(() => nativeAlertAction("Continuer la saisie")());

  // Then
  expect(screen).toHavePathname("/profile/edit");
  expect(screen.getByDisplayValue("Retained")).toBeOnTheScreen();
  expect(screen.queryByRole("button", { name: "Rechercher" })).toBeNull();
  expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();

  // When
  await act(() => router.back());
  await act(() => nativeAlertAction("Abandonner")());

  // Then
  expect(screen).toHavePathname("/profile");
  expect(await screen.findByText(account.username)).toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Profil", selected: true }),
  ).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.every(([, request]) => request?.method === "GET"),
  ).toBe(true);
});

it("recovers a whole-page initial account failure without establishing an account", async () => {
  // Given
  mockFetch.mockRejectedValue(new TypeError("Network unavailable"));
  const user = userEvent.setup();
  await openProfile();
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });

  // When
  await user.press(
    screen.getByRole("button", { name: "Signaler un problème" }),
  );

  // Then
  expect(await screen.findByText("Origine : profile")).toBeOnTheScreen();
  expect(screen).toHavePathnameWithParams("/support");
  await user.press(screen.getByRole("button", { name: "Fermer l’assistance" }));
  expect(screen).toHavePathname("/profile");
  expect(screen.queryByLabelText("Actualiser les données")).toBeNull();
  expect(
    screen.queryByRole("link", { name: "Politique de confidentialité" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Se déconnecter" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Modifier mon profil" }),
  ).not.toBeOnTheScreen();

  // When
  mockFetch.mockClear().mockImplementation(async () => Response.json(account));
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(await screen.findByText(account.username)).toBeOnTheScreen();
  expect(screen.getByLabelText("Actualiser les données")).toBeEnabled();
  expect(
    screen.queryByRole("alert", { name: "Oups, une erreur est survenue" }),
  ).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.every(([, request]) => request?.method === "GET"),
  ).toBe(true);
  expect(mockAuth0.webAuth).not.toHaveBeenCalled();
  expect(screen).toHavePathname("/profile");
});

it("returns a directly opened editor to its anchored profile overview", async () => {
  // Given
  const user = userEvent.setup();
  await openProfile("/profile/edit");
  await screen.findByDisplayValue(account.username);
  expect(screen).toHavePathname("/profile/edit");

  // When
  await user.press(screen.getByRole("button", { name: "Annuler" }));

  // Then
  expect(screen).toHavePathname("/profile");
  expect(await screen.findByText(account.username)).toBeOnTheScreen();
  expect(screen.getByRole("header", { name: "Mon profil" })).toBeOnTheScreen();
  expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();
});

it.each(["Retour", "Annuler"])(
  "confirms dirty %s after entering the unanchored editor from mounted tabs",
  async (departure) => {
    // Given: ordinary NAVIGATE, like a warm URL, does not add the cold-entry overview anchor.
    jest.spyOn(Alert, "alert").mockImplementation(() => {});
    const user = userEvent.setup();
    await openProfile("/search");
    await screen.findByText("Recherche ouverte");
    await testRouter.navigate("/profile/edit");
    await user.clear(await screen.findByLabelText("Pseudo"));
    await user.type(screen.getByLabelText("Pseudo"), "Warm_draft");

    // When
    await user.press(screen.getByRole("button", { name: departure }));

    // Then
    expect(Alert.alert).toHaveBeenCalledTimes(1);
    expect(screen).toHavePathname("/profile/edit");

    // When
    await act(() => nativeAlertAction("Continuer la saisie")());

    // Then
    expect(await screen.findByDisplayValue("Warm_draft")).toBeOnTheScreen();

    // When
    await user.press(screen.getByRole("button", { name: departure }));
    await act(() => nativeAlertAction("Abandonner")());

    // Then
    expect(screen).toHavePathname("/profile");
    expect(
      await screen.findByRole("header", { name: "Mon profil" }),
    ).toBeOnTheScreen();
    expect(screen.queryByDisplayValue("Warm_draft")).not.toBeOnTheScreen();
    expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();
    expect(
      mockFetch.mock.calls.every(([, request]) => request?.method === "GET"),
    ).toBe(true);
  },
);

it("returns from support to the unchanged profile draft", async () => {
  // Given
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await openProfile();
  await user.press(
    await screen.findByRole("button", { name: "Modifier mon profil" }),
  );
  await screen.findByDisplayValue(account.username);
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Help_draft");

  // When
  await act(() => router.push("/support"));

  // Then
  expect(await screen.findByText("Assistance ouverte")).toBeOnTheScreen();
  expect(screen).toHavePathname("/support");
  expect(Alert.alert).not.toHaveBeenCalled();

  // When
  await user.press(screen.getByRole("button", { name: "Fermer l’assistance" }));

  // Then
  expect(screen).toHavePathname("/profile/edit");
  expect(await screen.findByDisplayValue("Help_draft")).toBeOnTheScreen();
  expect(screen.queryByRole("button", { name: "Rechercher" })).toBeNull();
  expect(Alert.alert).not.toHaveBeenCalled();
  expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();
  expect(
    mockFetch.mock.calls.every(([, request]) => request?.method === "GET"),
  ).toBe(true);
});

it("keeps help available while the initial account is pending", async () => {
  // Given
  const response = Promise.withResolvers<Response>();
  mockFetch.mockReturnValue(response.promise);
  await openProfile();

  try {
    // When
    await screen.findByRole("progressbar", { name: "Chargement du profil" });
    await waitFor(() => expect(mockFetch).toHaveBeenCalled());

    // Then
    expect(screen.getAllByRole("progressbar")).toHaveLength(1);
    expect(
      screen.getByRole("button", { name: "Signaler un problème" }),
    ).toBeEnabled();
    expect(screen.queryByLabelText("Actualiser les données")).toBeNull();
    expect(
      screen.queryByRole("header", { name: "Informations légales" }),
    ).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("header", { name: "Mon compte" }),
    ).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: "Se déconnecter" }),
    ).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: "Se connecter" }),
    ).not.toBeOnTheScreen();

    // When
    await act(() => response.resolve(Response.json(account)));

    // Then
    expect(await screen.findByText(account.username)).toBeOnTheScreen();
    expect(
      screen.getByRole("header", { name: "Informations légales" }),
    ).toBeOnTheScreen();
    expect(
      screen.getByRole("header", { name: "Mon compte" }),
    ).toBeOnTheScreen();
  } finally {
    await act(() => response.resolve(Response.json(account)));
  }
});

it("treats a failed authentication restoration as a whole-page recovery rather than a guest", async () => {
  // Given
  mockAuth0.getCredentials.mockRejectedValueOnce(
    new Error("Native restoration unavailable"),
  );
  const user = userEvent.setup();
  await openProfile();

  // When
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });

  // Then
  expect(screen.getByRole("button", { name: "Réessayer" })).toBeEnabled();
  expect(
    screen.queryByRole("button", { name: "Se connecter" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("header", { name: "Mon compte" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("header", { name: "Informations légales" }),
  ).not.toBeOnTheScreen();
  expect(mockFetch).not.toHaveBeenCalled();

  // When
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(await screen.findByText(account.username)).toBeOnTheScreen();
  expect(mockAuth0.webAuth).not.toHaveBeenCalled();
  expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();
});

it.each(["/profile", "/profile/edit", "/profile/erase"] as const)(
  "%s names sign-in navigation explicitly after the native session expires",
  async (initialUrl) => {
    // Given: account reads and session state remain real; only HTTP/native I/O fails.
    mockAuth0.getCredentials.mockRejectedValue({
      code: "invalid_grant",
      message: "Credentials expired",
    });
    const user = userEvent.setup();
    await openProfile(initialUrl);
    const signIn = await screen.findByRole("button", { name: "Se connecter" });
    expect(screen.queryByRole("button", { name: "Réessayer" })).toBeNull();
    const reads = mockFetch.mock.calls.length;

    // When
    await user.press(signIn);

    // Then: this action opens the existing route without retrying a read or starting hosted login.
    expect(screen).toHavePathname("/sign-in");
    expect(
      screen.getByRole("button", { name: "Continuer en tant qu’invité" }),
    ).toBeOnTheScreen();
    expect(mockFetch).toHaveBeenCalledTimes(reads);
    expect(mockAuth0.webAuth).not.toHaveBeenCalled();
  },
);

it.each([503, 403])(
  "keeps the authorized overview usable while its initial photo loads and fails with %i",
  async (status) => {
    // Given
    const response = Promise.withResolvers<Response>();
    mockFetch.mockImplementation(async (url) =>
      String(url).endsWith("/photo")
        ? response.promise
        : Response.json({ ...account, hasPhoto: true }),
    );
    jest
      .spyOn(nativePreview, "binaryImagePreview")
      .mockResolvedValue("data:image/png;base64,accepted");
    await openProfile();

    try {
      // When
      await waitFor(() =>
        expect(
          mockFetch.mock.calls.some(([url]) => String(url).endsWith("/photo")),
        ).toBe(true),
      );

      // Then
      expect(await screen.findByText(account.username)).toBeOnTheScreen();
      expect(screen.getByText(account.email)).toBeOnTheScreen();
      expect(
        screen.getByRole("header", { name: "Mon compte" }),
      ).toBeOnTheScreen();
      expect(
        screen.getByRole("button", { name: "Modifier mon profil" }),
      ).toBeEnabled();
      expect(screen.getByLabelText("Actualiser les données")).toBeEnabled();
      expect(
        screen.queryByRole("progressbar", { name: "Chargement du profil" }),
      ).not.toBeOnTheScreen();

      // When
      await act(() => response.resolve(new Response(null, { status })));

      // Then
      expect(
        await screen.findByRole("image", {
          name: "Photo de profil indisponible",
        }),
      ).toBeOnTheScreen();
      expect(screen.getByText(account.username)).toBeOnTheScreen();
      expect(screen.getByText(account.email)).toBeOnTheScreen();
      expect(
        screen.getByRole("header", { name: "Informations légales" }),
      ).toBeOnTheScreen();
      expect(
        screen.getByRole("button", { name: "Modifier mon profil" }),
      ).toBeEnabled();
      expect(
        screen.queryByRole("alert", { name: "Oups, une erreur est survenue" }),
      ).not.toBeOnTheScreen();

      // When
      const png = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]);
      mockFetch.mockImplementation(async (url) =>
        String(url).endsWith("/photo")
          ? new Response(png, { headers: { "Content-Type": "image/png" } })
          : Response.json({ ...account, hasPhoto: true }),
      );
      await fireEvent(
        screen.getByLabelText("Actualiser les données"),
        "refresh",
      );

      // Then
      expect(
        await screen.findByRole("image", { name: "Photo de profil" }),
      ).toBeOnTheScreen();
      expect(screen.getByText(account.username)).toBeOnTheScreen();
      expect(
        screen.getByRole("header", { name: "Mon compte" }),
      ).toBeOnTheScreen();
      expect(
        screen.getByRole("button", { name: "Modifier mon profil" }),
      ).toBeEnabled();
    } finally {
      await act(() => response.resolve(new Response(null, { status })));
      await cleanup();
    }
  },
);

it.each([401, 403, 404])(
  "withdraws the overview after HTTP %i until a successful fresh read",
  async (status) => {
    // Given
    const user = userEvent.setup();
    await openProfile();
    await screen.findByText(account.username);
    mockFetch.mockResolvedValue(new Response(null, { status }));

    // When
    await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

    // Then
    await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
    expect(screen.queryByText(TECHNICAL_ERROR)).not.toBeOnTheScreen();
    expect(screen.queryByLabelText("Actualiser les données")).toBeNull();
    expect(screen.queryByText(account.username)).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("header", { name: "Mon compte" }),
    ).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("header", { name: "Informations légales" }),
    ).not.toBeOnTheScreen();

    // When
    mockFetch.mockRejectedValue(new TypeError("Network unavailable"));
    await user.press(screen.getByRole("button", { name: "Réessayer" }));

    // Then
    await screen.findByRole("button", { name: "Réessayer", busy: false });
    expect(screen.queryByText(account.username)).not.toBeOnTheScreen();

    // When
    mockFetch.mockResolvedValue(Response.json(account));
    await user.press(screen.getByRole("button", { name: "Réessayer" }));

    // Then
    expect(await screen.findByText(account.username)).toBeOnTheScreen();
    expect(
      screen.getByRole("button", { name: "Modifier mon profil" }),
    ).toBeEnabled();
    expect(mockAuth0.webAuth).not.toHaveBeenCalled();
  },
);

it("replaces the overview body with scoped recovery after a required account refresh fails", async () => {
  // Given
  process.env.EXPO_PUBLIC_INSTAGRAM_URL =
    "https://instagram.com/blockoutproject";
  const showPrivacyOptions = jest.fn<Promise<void>, []>().mockResolvedValue();
  await openProfile(
    "/profile",
    <AdvertisingChoicesEntry
      pending={false}
      showPrivacyOptions={showPrivacyOptions}
    />,
  );
  await screen.findByText(account.username);
  expect(screen.getByRole("link", { name: "Instagram" })).toBeEnabled();
  mockFetch.mockRejectedValue(new TypeError("Network unavailable"));

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(screen.queryByText(TECHNICAL_ERROR)).not.toBeOnTheScreen();
  expect(screen.queryByText(account.username)).not.toBeOnTheScreen();
  expect(screen.queryByLabelText("Instagram")).toBeNull();
  expect(screen.queryByText("V2.9.3")).toBeNull();
  expect(screen.getByRole("header", { name: "Mon compte" })).toBeOnTheScreen();
  expect(screen.queryByRole("button", { name: "Blockout Pro" })).toBeNull();
  expect(
    screen.getByRole("button", { name: "Signaler un problème" }),
  ).toBeEnabled();
  expect(screen.getByRole("header", { name: "Mon profil" })).toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "Réessayer" })).toBeEnabled();
  expect(
    screen.getByRole("button", { name: "Modifier mon profil" }),
  ).toBeEnabled();

  // When
  await userEvent.press(
    screen.getByRole("button", { name: "Choix publicitaires" }),
  );

  // Then
  expect(showPrivacyOptions).toHaveBeenCalledTimes(1);
});

/** Captures private query access without replacing the fixture's separately owned public cache. */
function PrivateQueries({ children }: Readonly<PropsWithChildren>) {
  const privateClient = useQueryClient();
  privateClient.setQueryDefaults([], { retry: false, gcTime: Infinity });
  privateClient.setMutationDefaults([], { gcTime: Infinity });
  useLayoutEffect(() => {
    client = privateClient;
  }, [privateClient]);
  return children;
}
