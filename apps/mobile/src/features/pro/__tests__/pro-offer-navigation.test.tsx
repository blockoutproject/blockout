import { useLayoutEffect, type PropsWithChildren } from "react";
import AsyncStorage from "@react-native-async-storage/async-storage";
import { AccessibilityInfo, Text } from "react-native";
import { Stack, router } from "expo-router";
import { renderRouter } from "expo-router/testing-library";
import { QueryClientProvider, useQueryClient } from "@tanstack/react-query";
import {
  act,
  cleanup,
  fireEvent,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import TabsLayout from "@/app/(ordinary)/(tabs)/_layout";
import SignInInvitationRoute from "@/app/(ordinary)/sign-in-invitation";
import { redirectSystemPath } from "@/app/+native-intent";
import SharedTabLayout, {
  unstable_settings as sharedTabSettings,
} from "@/app/(ordinary)/(tabs)/(discovery,following,home,profile)/_layout";
import ProfileLayout, {
  unstable_settings as profileSettings,
} from "@/app/(ordinary)/(tabs)/(profile)/profile/_layout";
import { useBottomContentInset } from "@/shared/components/bottom-content-inset";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import HomeLayout, {
  unstable_settings as homeSettings,
} from "@/app/(ordinary)/(tabs)/(home)/(personal)/_layout";
import { defaultOffering } from "../test-support/offering";
import { sheetScreenOptions } from "@/shared/components/sheet";
import {
  AccountSessionProvider,
  useAccountSession,
  type AccountSession,
} from "@/features/accounts/session/account-session-provider";
import { mockAuth0 } from "@/features/accounts/test-support/native-auth0";
import { accountResponse as mockAccountResponse } from "@/features/accounts/test-support/account-response";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { AccessAdmissionProvider } from "@/features/access/queries/use-access-admission";
import { applicationAccessResponse as mockApplicationAccessResponse } from "@/shared/api/test-support/application-access";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { ProProvider, usePro, type ProContext } from "../pro-provider";
import * as proSessionModule from "../pro-session";
import { customerInfo, entitlement } from "../test-support/customer-info";
import { mockPurchases } from "../test-support/native-purchases";
import { prepareProNativeIO } from "../test-support/pro-harness";

jest.mock("expo/fetch", () => ({
  fetch: jest.fn(async (url: RequestInfo | URL) =>
    Response.json(
      String(url).endsWith("/application-access")
        ? mockApplicationAccessResponse()
        : mockAccountResponse(),
    ),
  ),
}));
jest.mock("expo-constants", () => ({
  __esModule: true,
  default: {
    expoConfig: {
      extra: {
        revenueCat: { iosApiKey: "test_public", offeringIdentifier: "default" },
      },
    },
  },
}));
jest.mock("react-native-purchases", () => ({
  __esModule: true,
  default: jest.requireActual("../test-support/native-purchases").mockPurchases,
}));
jest.mock("react-native-purchases-ui", () => {
  const { Text } = jest.requireActual("react-native");
  return {
    __esModule: true,
    default: { Paywall: () => <Text>Native paywall double</Text> },
  };
});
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

const benefit = "Sans publicité";
const offerName = `Blockout Pro, ${benefit}`;
const entityId = "00000000-0000-4000-8000-000000000720";
const environment = { ...process.env };
let client = createQueryClient();
let account: AccountSession;
let pro: ProContext;

beforeEach(async () => {
  await AsyncStorage.clear();
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_DOMAIN = "identity.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID = "mobile-test";
  jest.replaceProperty(
    proSessionModule,
    "proSession",
    proSessionModule.createProSession(),
  );
  prepareProNativeIO();
  mockPurchases.getOfferings.mockReset().mockResolvedValue({
    current: null,
    all: {
      default: {
        ...defaultOffering,
        monthly: defaultOffering.availablePackages[0] ?? null,
      },
    },
  });
  client = createQueryClient();
});

afterEach(async () => {
  await cleanup();
  client.clear();
  process.env = { ...environment };
  jest.restoreAllMocks();
});

/** Real session, SDK-state consumption, access query and theme; only native I/O and HTTP are controlled. */
function JourneyProviders({ children }: Readonly<PropsWithChildren>) {
  return (
    <QueryClientProvider client={client}>
      <ThemeProvider>
        <ApplicationAccessProvider>
          <AccountSessionProvider>
            <AccessAdmissionProvider>
              <ActionFeedbackProvider scopeKey="test">
                <ProProvider>{children}</ProProvider>
              </ActionFeedbackProvider>
            </AccessAdmissionProvider>
          </AccountSessionProvider>
        </ApplicationAccessProvider>
      </ThemeProvider>
    </QueryClientProvider>
  );
}

/** Captures public lifecycle commands without replacing the providers or Router behavior under test. */
function JourneyLayout() {
  useQueryClient().setQueryDefaults([], { retry: false, gcTime: Infinity });
  const currentAccount = useAccountSession();
  const currentPro = usePro();
  useLayoutEffect(() => {
    account = currentAccount;
    pro = currentPro;
  }, [currentAccount, currentPro]);
  return (
    <Stack screenOptions={{ headerShown: false, animation: "none" }}>
      <Stack.Screen name="(tabs)" />
      <Stack.Screen name="invitation" options={sheetScreenOptions} />
      <Stack.Screen name="sign-in-invitation" options={sheetScreenOptions} />
      <Stack.Screen
        name="search/(sheets)/filters"
        options={sheetScreenOptions}
      />
    </Stack>
  );
}

/** Observes the shared content-clearance contract through a real tab route. */
function TabDestination({ name }: Readonly<{ name: string }>) {
  const bottom = useBottomContentInset();
  return (
    <>
      <Text>{name} destination</Text>
      <Text>{`Bottom clearance: ${bottom}`}</Text>
    </>
  );
}

/** Keeps the production tab stacks and profile anchor; probes omit unrelated feature reads and forms. */
async function openJourney(initialUrl = "/search") {
  await renderRouter(
    {
      _layout: () => <Stack screenOptions={{ headerShown: false }} />,
      "(ordinary)/_layout": JourneyLayout,
      "+native-intent": { redirectSystemPath },
      "(ordinary)/(tabs)/_layout": TabsLayout,
      "(ordinary)/(tabs)/(discovery,following,home,profile)/_layout": {
        default: SharedTabLayout,
        unstable_settings: sharedTabSettings,
      },
      "(ordinary)/(tabs)/(home)/(personal)/_layout": {
        default: HomeLayout,
        unstable_settings: homeSettings,
      },
      "(ordinary)/(tabs)/(home)/(personal)/index": () => (
        <Text>Home destination</Text>
      ),
      "(ordinary)/(tabs)/(discovery)/search": () => (
        <TabDestination name="Search" />
      ),
      "(ordinary)/search/(sheets)/filters": () => (
        <Text>Filter destination</Text>
      ),
      "(ordinary)/(tabs)/(following)/following": () => (
        <Text>Following destination</Text>
      ),
      "(ordinary)/(tabs)/(home)/(personal)/notifications": () => (
        <Text>Notifications destination</Text>
      ),
      "(ordinary)/(tabs)/(profile)/profile/_layout": {
        default: ProfileLayout,
        unstable_settings: profileSettings,
      },
      "(ordinary)/(tabs)/(profile)/profile/index": () => (
        <TabDestination name="Profile" />
      ),
      "(ordinary)/(tabs)/(profile)/profile/(forms)/edit": () => (
        <Text>Edit destination</Text>
      ),
      "(ordinary)/(tabs)/(profile)/profile/(forms)/erase": () => (
        <Text>Erase destination</Text>
      ),
      "(ordinary)/(tabs)/(discovery,following,home,profile)/clubs/[clubId]":
        () => <Text>Club destination</Text>,
      "(ordinary)/(tabs)/(discovery,following,home,profile)/pools/[poolId]":
        () => <Text>Pool destination</Text>,
      "(ordinary)/(tabs)/(discovery,following,home,profile)/teams/[teamId]":
        () => <Text>Team destination</Text>,
      "(ordinary)/(tabs)/(discovery,following,home,profile)/matches/[matchId]":
        () => <Text>Match destination</Text>,
      "(ordinary)/invitation": () => <Text>Invitation destination</Text>,
      "(ordinary)/sign-in-invitation": SignInInvitationRoute,
    },
    { initialUrl, wrapper: JourneyProviders },
  );
}

it.each(["/", "/search", "/following", "/notifications", "/profile"])(
  "shows the localized monthly offer with every visible free-account tab bar at %s",
  async (path) => {
    // Given: a current authenticated account with SDK-established inactive rights.

    // When
    await openJourney(path);

    // Then
    expect(
      await screen.findByRole("button", {
        name: offerName,
        value: { text: "4,29 €/mois" },
      }),
    ).toBeVisible();
    expect(screen.getByRole("button", { name: "Rechercher" })).toBeVisible();
  },
);

it("keeps the inbox under Home and restores each icon-only destination on reselect", async () => {
  // Given
  const user = userEvent.setup();
  await openJourney("/");
  await screen.findByRole("button", { name: offerName });
  for (const name of ["Accueil", "Rechercher", "Suivis", "Profil"]) {
    expect(screen.getByRole("button", { name })).toBeVisible();
    expect(screen.queryByText(name)).toBeNull();
  }
  expect(screen.queryByRole("button", { name: "Notifications" })).toBeNull();

  // When
  await act(() => router.push("/notifications"));
  await act(() => router.push(`/matches/${entityId}`));
  await user.press(screen.getByRole("button", { name: "Suivis" }));
  await act(() => router.push(`/teams/${entityId}`));
  await user.press(screen.getByRole("button", { name: "Accueil" }));

  // Then
  expect(screen).toHavePathname(`/matches/${entityId}`);
  await act(() => router.back());
  expect(screen).toHavePathname("/notifications");
  await user.press(screen.getByRole("button", { name: "Accueil" }));
  expect(screen).toHavePathname("/");
  await user.press(screen.getByRole("button", { name: "Suivis" }));
  expect(screen).toHavePathname(`/teams/${entityId}`);
  await user.press(screen.getByRole("button", { name: "Suivis" }));
  expect(screen).toHavePathname("/following");
});

it("alternates the localized price with each banner message", async () => {
  // Given
  const captions = [
    benefit,
    "4,29 €/mois",
    "Pour faire vivre l’app",
    "4,29 €/mois",
    "Le café du dev ☕️",
    "4,29 €/mois",
  ];

  // When
  await openJourney();
  const offer = await screen.findByRole("button", {
    name: offerName,
    value: { text: "4,29 €/mois" },
  });

  // Then: rotating captions are decorative under the banner's accessible label.
  expect(offer).toHaveTextContent(/^Blockout\s*Pro/);
  const frames = screen.getAllByText(
    new RegExp(`^(?:${captions.join("|")})$`, "u"),
    { includeHiddenElements: true },
  );
  const cycle = frames.slice(0, captions.length);
  expect(cycle).toHaveLength(captions.length);
  for (const [index, caption] of captions.entries()) {
    expect(cycle[index]).toHaveTextContent(caption);
  }
});

it.each([
  { root: "/", selected: "Accueil", kind: "clubs" },
  { root: "/search", selected: "Rechercher", kind: "pools" },
  { root: "/notifications", selected: "Accueil", kind: "matches" },
  { root: "/following", selected: "Suivis", kind: "teams" },
  { root: "/profile", selected: "Profil", kind: "teams" },
])(
  "retains $selected and its native Back history on a $kind detail",
  async ({ root, selected, kind }) => {
    // Given
    await openJourney(root);
    await screen.findByRole("button", { name: offerName });

    // When
    await act(() => router.push(`/${kind}/${entityId}`));

    // Then
    expect(screen).toHavePathname(`/${kind}/${entityId}`);
    expect(
      screen.getByRole("button", { name: selected, selected: true }),
    ).toBeVisible();
    expect(screen.getByRole("button", { name: offerName })).toBeVisible();

    // When
    await act(() => router.back());

    // Then
    expect(screen).toHavePathname(root);
    expect(
      screen.getByRole("button", { name: selected, selected: true }),
    ).toBeVisible();
  },
);

it.each(["clubs", "pools", "teams", "matches"])(
  "defaults a direct %s detail to Search and returns to its root",
  async (kind) => {
    // Given
    const path = `/${kind}/${entityId}`;

    // When
    await openJourney(path);

    // Then
    await screen.findByRole("button", { name: offerName });
    expect(screen).toHavePathname(path);
    expect(
      screen.getByRole("button", { name: "Rechercher", selected: true }),
    ).toBeVisible();

    // When
    await act(() => router.back());

    // Then
    expect(screen).toHavePathname("/search");
  },
);

it("opens a rewritten warm sporting link in Search after visiting Home", async () => {
  // Given: the public system-path adapter and Router remain real; native URL delivery is observed on devices.
  const user = userEvent.setup();
  await openJourney("/");
  await screen.findByRole("button", { name: offerName });

  // When
  const destination = redirectSystemPath({
    path: `blockout-local://teams/${entityId}?tab=matches&label=Rives%20Est#standings`,
    initial: false,
  });
  await act(() => router.navigate(destination));

  // Then
  expect(screen).toHavePathname(`/teams/${entityId}`);
  expect(screen).toHaveSearchParams({
    teamId: entityId,
    tab: "matches",
    label: "Rives Est",
    "#": "standings",
  });
  expect(
    screen.getByRole("button", { name: "Rechercher", selected: true }),
  ).toBeVisible();

  // When
  await act(() => router.back());

  // Then
  expect(screen).toHavePathname("/");
  expect(
    screen.getByRole("button", { name: "Accueil", selected: true }),
  ).toBeVisible();

  // When
  await user.press(screen.getByRole("button", { name: "Rechercher" }));

  // Then
  expect(screen).toHavePathname(`/teams/${entityId}`);
  expect(
    screen.getByRole("button", { name: "Rechercher", selected: true }),
  ).toBeVisible();

  // When
  await user.press(screen.getByRole("button", { name: "Rechercher" }));

  // Then
  expect(screen).toHavePathname("/search");
  expect(screen.getByText("Search destination")).toBeVisible();
});

it("restores the same sporting detail and tab after dismissing an outer native sheet", async () => {
  // Given
  await openJourney("/notifications");
  await screen.findByRole("button", { name: offerName });
  await act(() => router.push(`/matches/${entityId}`));

  // When
  await act(() => router.push("/invitation"));

  // Then
  expect(screen.getByText("Invitation destination")).toBeVisible();
  expect(screen.queryByRole("button", { name: "Rechercher" })).toBeNull();
  expect(screen.queryByRole("button", { name: offerName })).toBeNull();

  // When
  await act(() => router.back());

  // Then
  expect(screen).toHavePathname(`/matches/${entityId}`);
  expect(
    screen.getByRole("button", { name: "Accueil", selected: true }),
  ).toBeVisible();
  expect(screen.getByRole("button", { name: offerName })).toBeVisible();
});

it.each([
  { form: "edit", presentation: "hides", visibleCount: 0 },
  { form: "erase", presentation: "keeps", visibleCount: 1 },
])(
  "$presentation the bar and offer on the dedicated Profile $form form",
  async ({ form, visibleCount }) => {
    // Given
    await openJourney("/profile");
    await screen.findByRole("button", { name: offerName });

    // When
    await act(() => router.push(`/profile/${form}`));

    // Then
    expect(screen).toHavePathname(`/profile/${form}`);
    expect(
      screen.queryAllByRole("button", { name: "Rechercher" }),
    ).toHaveLength(visibleCount);
    expect(screen.queryAllByRole("button", { name: offerName })).toHaveLength(
      visibleCount,
    );

    // When
    await act(() => router.back());

    // Then
    expect(screen).toHavePathname("/profile");
    expect(
      screen.getByRole("button", { name: "Profil", selected: true }),
    ).toBeVisible();
    expect(screen.getByRole("button", { name: offerName })).toBeVisible();
  },
);

it("opens the native paywall from the banner without changing the originating tab", async () => {
  // Given
  const user = userEvent.setup();
  await openJourney();
  const offer = await screen.findByRole("button", {
    name: offerName,
    value: { text: "4,29 €/mois" },
  });
  const offering =
    Promise.withResolvers<
      Awaited<ReturnType<typeof mockPurchases.getOfferings>>
    >();
  mockPurchases.getOfferings.mockReturnValueOnce(offering.promise);

  // When
  await user.press(offer);

  // Then
  expect(
    screen.getByRole("button", { name: offerName, busy: true }),
  ).toBeDisabled();
  expect(
    screen.getByTestId("action-progress", { includeHiddenElements: true }),
  ).toBeOnTheScreen();
  await act(() =>
    offering.resolve({ current: null, all: { default: defaultOffering } }),
  );
  expect(await screen.findByText("Native paywall double")).toBeOnTheScreen();
  expect(screen).toHavePathname("/search");
});

it("keeps the Pro banner actionable when the monthly price read fails", async () => {
  // Given
  mockPurchases.getOfferings.mockRejectedValueOnce(new Error("Unavailable"));
  const user = userEvent.setup();
  await openJourney();
  const offer = await screen.findByRole("button", { name: offerName });

  expect(screen.getByText(benefit)).toBeVisible();

  // When
  await user.press(offer);

  // Then
  expect(await screen.findByText("Native paywall double")).toBeOnTheScreen();
  expect(screen).toHavePathname("/search");
});

it.each([
  { session: "guest", signedIn: false },
  { session: "free account", signedIn: true },
])(
  "keeps the benefit fixed for a $session with reduced motion",
  async ({ signedIn }) => {
    // Given
    mockAuth0.hasValidCredentials.mockResolvedValue(signedIn);
    jest
      .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
      .mockResolvedValue(true);

    // When
    await openJourney();

    // Then
    expect(
      await screen.findByRole("button", { name: offerName }),
    ).toBeVisible();
    expect(screen.getByText(benefit)).toBeVisible();
    for (const caption of [
      "4,29 €/mois",
      "Pour faire vivre l’app",
      "Le café du dev ☕️",
    ]) {
      expect(
        screen.queryByText(caption, { includeHiddenElements: true }),
      ).toBeNull();
    }
  },
);

it("keeps the guest banner on public screens and opens the compact sign-in sheet", async () => {
  // Given
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  jest
    .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
    .mockResolvedValue(false);
  const user = userEvent.setup();

  // When
  await openJourney();

  // Then
  expect(
    await screen.findByRole("button", {
      name: offerName,
      value: { text: "4,29 €/mois" },
    }),
  ).toBeVisible();
  expect(
    screen.getByText("Pour faire vivre l’app", { includeHiddenElements: true }),
  ).toBeOnTheScreen();
  expect(
    screen.getByText("Le café du dev ☕️", { includeHiddenElements: true }),
  ).toBeOnTheScreen();

  // When
  await act(() => router.push(`/teams/${entityId}`));
  await screen.findByText("Team destination");
  await user.press(await screen.findByRole("button", { name: offerName }));

  // Then
  expect(
    await screen.findByText("Connectez-vous pour accéder à Blockout Pro"),
  ).toBeVisible();
  expect(screen.queryByRole("header", { name: "Connexion" })).toBeNull();
  expect(screen.getByRole("button", { name: "Se connecter" })).toBeVisible();
  expect(screen.queryByText("Native paywall double")).toBeNull();

  // When
  await user.press(screen.getByRole("button", { name: "Fermer" }));

  // Then
  expect(await screen.findByText("Team destination")).toBeVisible();
  expect(screen.getByRole("button", { name: offerName })).toBeVisible();
  expect(screen.queryByRole("button", { name: "Accueil" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Suivis" })).toBeNull();
  expect(screen.getByRole("button", { name: "Profil" })).toBeVisible();
  expect(mockPurchases.configure).toHaveBeenCalledWith({
    apiKey: "test_public",
    appUserID: expect.stringMatching(/^pro-catalog-/u),
  });
  expect(mockPurchases.getCustomerInfo).not.toHaveBeenCalled();
});

it.each(["active", "unavailable"])(
  "does not show the Pro banner for %s rights",
  async (state) => {
    // Given: native identity/SDK I/O supplies this actual provider state.
    if (state === "active") {
      const active = { "Blockout Pro": entitlement() };
      mockPurchases.getCustomerInfo.mockResolvedValue(
        customerInfo({
          active,
          all: active,
          verification: mockPurchases.VERIFICATION_RESULT.NOT_REQUESTED,
        }),
      );
    } else {
      mockPurchases.getCustomerInfo.mockRejectedValue(new Error("Unavailable"));
    }

    // When
    await openJourney(`/teams/${entityId}`);
    await waitFor(() => expect(pro.state.status).toBe(state));

    // Then
    expect(screen.getByRole("button", { name: "Rechercher" })).toBeVisible();
    expect(screen.queryByRole("button", { name: offerName })).toBeNull();
    expect(mockPurchases.getOfferings).not.toHaveBeenCalled();
  },
);

it("retains the bar and offer beneath an existing contextual route", async () => {
  // Given
  await openJourney();
  await screen.findByRole("button", { name: offerName });

  // When
  await act(() => router.push("/search/filters"));

  // Then
  expect(await screen.findByText("Filter destination")).toBeVisible();
  expect(
    screen.getByRole("button", {
      name: "Rechercher",
      includeHiddenElements: true,
    }),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("button", {
      name: offerName,
      includeHiddenElements: true,
    }),
  ).toBeOnTheScreen();
});

it("hides the offer for active rights and clears the account price on sign-out", async () => {
  // Given
  jest
    .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
    .mockResolvedValue(false);
  await openJourney();
  await screen.findByRole("button", { name: offerName });
  const active = { "Blockout Pro": entitlement() };
  mockPurchases.getCustomerInfo.mockResolvedValue(
    customerInfo({
      active,
      all: active,
      verification: mockPurchases.VERIFICATION_RESULT.NOT_REQUESTED,
    }),
  );

  // When
  await act(() => proSessionModule.proSession.refresh(account));

  // Then
  expect(screen.queryByRole("button", { name: offerName })).toBeNull();

  // When
  const inactive = customerInfo({
    active: {},
    all: {},
    verification: mockPurchases.VERIFICATION_RESULT.NOT_REQUESTED,
  });
  mockPurchases.getCustomerInfo.mockResolvedValue(inactive);
  await act(() => proSessionModule.proSession.refresh(account));
  await screen.findByRole("button", {
    name: offerName,
    value: { text: "4,29 €/mois" },
  });
  mockPurchases.getOfferings.mockResolvedValue({ all: {}, current: null });
  await act(() => account.clearCredentials());

  // Then
  expect(await screen.findByRole("button", { name: offerName })).toBeVisible();
  expect(
    screen.queryByText("4,29 €/mois", { includeHiddenElements: true }),
  ).toBeNull();
  expect(screen.getByRole("button", { name: "Rechercher" })).toBeVisible();
});

it("does not encourage a second purchase while payment is pending or paid but unverified", async () => {
  // Given
  await openJourney();
  await screen.findByRole("button", { name: offerName });

  // When
  await act(() =>
    proSessionModule.proSession.completeOperation(account, "pending"),
  );

  // Then
  expect(screen.queryByRole("button", { name: offerName })).toBeNull();

  // When
  await act(() =>
    proSessionModule.proSession.completeOperation(
      account,
      "purchased",
      customerInfo({
        active: {},
        all: {},
        verification: mockPurchases.VERIFICATION_RESULT.NOT_REQUESTED,
      }),
    ),
  );

  // Then
  expect(screen.queryByRole("button", { name: offerName })).toBeNull();
});

it.each([
  ["/search", "/search/filters"],
  ["/search", "/invitation"],
  ["/profile", "/profile/edit"],
] as const)(
  "preserves the measured clearance of %s while presenting %s",
  async (from, destination) => {
    // Given: native layout measures the whole navigation group; only native geometry is supplied.
    await openJourney(from);
    const offer = await screen.findByRole("button", { name: offerName });
    // Layout does not bubble natively; dispatch it on the measured host itself.
    let navigationGroup = offer;
    while (
      typeof navigationGroup.props.onLayout !== "function" &&
      navigationGroup.parent
    ) {
      navigationGroup = navigationGroup.parent;
    }
    await fireEvent(navigationGroup, "layout", {
      nativeEvent: { layout: { x: 0, y: 0, width: 390, height: 64 } },
    });
    expect(screen.getByText("Bottom clearance: 72")).toBeVisible();

    // When
    await act(() => router.push(destination));

    // Then: the presenting page keeps its clearance even when native accessibility hides it.
    expect(
      screen.getByText("Bottom clearance: 72", { includeHiddenElements: true }),
    ).toBeOnTheScreen();

    // When
    await act(() => router.back());

    // Then
    expect(screen.getByText("Bottom clearance: 72")).toBeVisible();
  },
);
