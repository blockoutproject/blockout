import { accountResponse as mockAccountResponse } from "@/features/accounts/test-support/account-response";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import { fetch } from "expo/fetch";
import * as proSessionModule from "../pro-session";
import AsyncStorage from "@react-native-async-storage/async-storage";
import { act, cleanup, render, screen } from "@testing-library/react-native";
import { Stack } from "expo-router";
import { useEffect, type ComponentType } from "react";
import { Appearance } from "react-native";
import RootLayout from "@/app/_layout";
import { useAccountSession } from "@/features/accounts/session/account-session-provider";
import type { AccountSession } from "@/features/accounts";
import { ProStatus } from "../presentation";
import { customerInfo, entitlement } from "../test-support/customer-info";
import { mockPurchases } from "../test-support/native-purchases";
import { prepareProNativeIO } from "../test-support/pro-harness";

jest.unmock("react-native/Libraries/Utilities/useColorScheme");
jest.mock("expo-router", () => ({
  ...jest.requireActual("expo-router"),
  Stack: jest.fn(),
  // Keep the real account and Pro owners while replacing just the destination.
  useRootNavigationState: () => ({ key: "synthetic-root" }),
}));
jest.mock("expo-constants", () => ({
  __esModule: true,
  default: {
    expoConfig: { extra: { revenueCat: { iosApiKey: "test_public" } } },
  },
}));
jest.mock("react-native-purchases", () => ({
  __esModule: true,
  default: jest.requireActual("../test-support/native-purchases").mockPurchases,
}));
jest.mock("@sentry/react-native", () => ({
  init: jest.fn(),
  captureException: jest.fn(),
  wrap: (component: ComponentType) => component,
}));
jest.mock("@/features/onboarding/initialize-v2-installation", () => ({
  initializeV2Installation: jest.fn(),
}));
jest.mock("@react-native-async-storage/async-storage", () =>
  jest.requireActual(
    "@react-native-async-storage/async-storage/jest/async-storage-mock",
  ),
);
jest.mock("react-native-auth0", () => {
  jest.requireActual("react-native").NativeModules.A0Auth0 = jest.requireActual(
    "@/features/accounts/test-support/native-auth0",
  ).mockAuth0;
  return jest.requireActual("react-native-auth0");
});
jest.mock("expo/fetch", () => ({ fetch: jest.fn() }));
let account: AccountSession;
const previousEnvironment = { ...process.env };

beforeEach(async () => {
  process.env.EXPO_PUBLIC_AUTH0_DOMAIN = "identity.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID = "mobile-test";
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  jest.replaceProperty(
    proSessionModule,
    "proSession",
    proSessionModule.createProSession(),
  );
  await AsyncStorage.clear();
  prepareProNativeIO();
  jest
    .mocked(fetch)
    .mockReset()
    .mockImplementation(async (url) => {
      if (String(url).endsWith("/accounts/me")) {
        return Response.json(mockAccountResponse()) as Awaited<
          ReturnType<typeof fetch>
        >;
      }
      return (
        String(url).endsWith("/application-access")
          ? Response.json(applicationAccessResponse())
          : new Response(null, { status: 404 })
      ) as Awaited<ReturnType<typeof fetch>>;
    });
  jest.spyOn(Appearance, "getColorScheme").mockReturnValue("dark");
  jest.mocked(Stack).mockImplementation(AppearanceRoute);
});
afterEach(async () => {
  await cleanup();
  jest.restoreAllMocks();
  process.env = { ...previousEnvironment };
});

/** Reads the root composition while its Query, Auth0/session, Pro and theme owners stay real. */
function AppearanceRoute() {
  const currentAccount = useAccountSession();
  useEffect(() => {
    account = currentAccount;
  }, [currentAccount]);
  return <ProStatus />;
}

it("clears gifted Pro status on sign-out even while its consumer stays mounted", async () => {
  // Given
  const active = { "Blockout Pro": entitlement({ store: "PROMOTIONAL" }) };
  mockPurchases.getCustomerInfo.mockResolvedValueOnce(
    customerInfo({
      active,
      all: active,
      verification: mockPurchases.VERIFICATION_RESULT.NOT_REQUESTED,
    }),
  );
  await render(<RootLayout />);
  expect(await screen.findByText("Compte Pro")).toBeVisible();

  // When
  await act(() => account.clearCredentials());

  // Then
  expect(account.status).toBe("guest");
  expect(screen.queryByText(/^Compte (gratuit|Pro)$/)).toBeNull();
});
