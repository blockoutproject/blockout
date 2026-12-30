import type { ComponentType } from "react";
import type { QueryClient } from "@tanstack/react-query";
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import {
  credentialsFor,
  mockAuth0,
} from "@/features/accounts/test-support/native-auth0";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import { accountResponse } from "@/features/accounts/test-support/account-response";
import { getGetMyAccountQueryKey } from "../../../../.generated/mobile";
import { ownContributions } from "../test-support/contribution-data";
import {
  ConsultationProviders,
  consultationPublicClient,
} from "@/features/sporting/test-support/consultation-providers";
import { MatchScreen } from "@/features/sporting/screens/match-screen";
import {
  matchDetail,
  sportingId,
} from "@/features/sporting/test-support/consultation-data";
import * as proSessionModule from "@/features/pro/pro-session";
import { prepareProNativeIO } from "@/features/pro/test-support/pro-harness";

jest.mock("@sentry/react-native", () => ({
  init: jest.fn(),
  captureException: jest.fn(),
  wrap: (component: ComponentType) => component,
}));
jest.mock("@react-native-async-storage/async-storage", () =>
  jest.requireActual(
    "@react-native-async-storage/async-storage/jest/async-storage-mock",
  ),
);
jest.mock("react-native-purchases", () => ({
  __esModule: true,
  default: jest.requireActual("@/features/pro/test-support/native-purchases")
    .mockPurchases,
}));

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
  useRouter: () => ({ push: mockPush }),
  useNavigation: () => ({ isFocused: () => true }),
}));
const mockPush = jest.fn();
jest.mock("expo/fetch", () => ({
  fetch: (url: RequestInfo | URL, init?: RequestInit) => mockFetch(url, init),
}));
const mockFetch = jest.fn<
  Promise<Response>,
  [RequestInfo | URL, RequestInit?]
>();
const previous = { ...process.env };

let client: QueryClient;
let privateClient: QueryClient;
let detail: ReturnType<typeof matchDetail>;
let context: ReturnType<typeof ownContributions>;
let account: ReturnType<typeof accountResponse>;

const publishedVersion = {
  id: "00000000-0000-4000-8000-000000000099",
  url: "https://youtu.be/published",
  platform: "youtube",
  state: "active",
  submittedAt: "2026-10-01T10:00:00Z",
  canWithdraw: true,
} as const;

function captureClient(current: QueryClient) {
  privateClient = current;
}

function renderMatch() {
  return render(
    <ConsultationProviders publicClient={client} onClient={captureClient}>
      <MatchScreen matchId={sportingId} />
    </ConsultationProviders>,
  );
}

async function respond(url: RequestInfo | URL) {
  const path = new URL(String(url)).pathname;
  if (path.endsWith("/application-access")) {
    return Response.json(applicationAccessResponse());
  }
  if (path.endsWith("/me")) {
    return Response.json(account);
  }
  return Response.json(
    path.includes("/stream-contributions") ? context : detail,
  );
}

beforeEach(() => {
  jest.useFakeTimers();
  jest.replaceProperty(
    proSessionModule,
    "proSession",
    proSessionModule.createProSession(),
  );
  prepareProNativeIO();
  client = consultationPublicClient();
  detail = matchDetail();
  account = accountResponse();
  mockPush.mockReset();
  Object.assign(process.env, {
    EXPO_PUBLIC_AUTH0_DOMAIN: "identity.example.invalid",
    EXPO_PUBLIC_AUTH0_CLIENT_ID: "mobile-test",
    EXPO_PUBLIC_API_URL: "https://api.example.invalid",
  });
  jest.mocked(initializeV2Installation).mockResolvedValue();
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(true);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("auth0|synthetic"));
  context = ownContributions();
  mockFetch.mockReset().mockImplementation(respond);
});

afterEach(async () => {
  await waitFor(() => expect(privateClient.isFetching()).toBe(0));
  await act(async () => {
    await privateClient.cancelQueries();
  });
  await cleanup();
  client.clear();
  privateClient?.clear();
  // Await pending native/Query batches before restoring the test's real timer environment.
  await act(async () => jest.runOnlyPendingTimersAsync());
  jest.useRealTimers();
  process.env = { ...previous };
  jest.restoreAllMocks();
});

it.each(["refused", "owner outage", "profile outage"])(
  "offers the action after match refresh recovers from %s",
  async (initial) => {
    // Given: an initially unavailable action on the real match screen and Query owners.
    context = ownContributions({
      eligibility: {
        canSubmit: false,
        requiresApproval: false,
        reason: "La publication ouvre une heure avant le match.",
      },
    });
    let recovering = false;
    mockFetch.mockImplementation(async (url) => {
      if (
        !recovering &&
        ((initial === "owner outage" &&
          String(url).includes("/stream-contributions")) ||
          (initial === "profile outage" && String(url).endsWith("/me")))
      ) {
        throw new TypeError("Controlled test network failure");
      }
      return respond(url);
    });
    await renderMatch();
    await waitFor(() =>
      expect(mockFetch).toHaveBeenCalledWith(
        expect.stringContaining(
          initial === "profile outage" ? "/me" : "/stream-contributions",
        ),
        expect.anything(),
      ),
    );
    await waitFor(() => expect(privateClient.isFetching()).toBe(0));
    expect(
      screen.queryByRole("button", { name: "Proposer un lien" }),
    ).not.toBeOnTheScreen();

    // When: time-dependent eligibility changes and the user refreshes the match itself.
    recovering = true;
    context = ownContributions();
    await fireEvent(
      await screen.findByLabelText("Actualiser les données"),
      "refresh",
    );

    // Then: the same entry becomes usable without remount, polling or a separate permission flow.
    expect(
      await screen.findByRole("button", { name: "Proposer un lien" }),
    ).toBeOnTheScreen();
  },
);

it.each([false, true])(
  "keeps only the public viewing action when proposal is unavailable and URL=%s",
  async (published) => {
    // Given
    context = ownContributions({
      eligibility: {
        canSubmit: false,
        requiresApproval: false,
        reason: "Publication fermée",
      },
    });
    if (published) {
      detail.streamUrl = "https://video.example.invalid/live";
    }

    // When
    await renderMatch();
    await screen.findByText("Home");
    await waitFor(() => expect(privateClient.isFetching()).toBe(0));

    // Then
    expect(screen.queryByText("Lien de diffusion")).toBeNull();
    expect(screen.queryByText("video.example.invalid")).toBeNull();
    if (published) {
      expect(
        screen.getByRole("link", { name: "Regarder le live" }),
      ).toBeOnTheScreen();
    } else {
      expect(screen.queryByRole("link", { name: /^Regarder / })).toBeNull();
    }
    expect(
      screen.queryByRole("button", { name: "Proposer un lien" }),
    ).not.toBeOnTheScreen();
    expect(screen.queryByText("Publication fermée")).not.toBeOnTheScreen();
    expect(
      screen.queryByText("Aucun lien disponible pour ce match."),
    ).not.toBeOnTheScreen();
  },
);

it.each(["exact owner", "different owner", "missing projection"] as const)(
  "selects the public action from the independent active identity: %s",
  async (ownership) => {
    // Given: twenty newer personal versions do not contain the currently published version.
    const active =
      ownership === "different owner"
        ? { ...publishedVersion, id: "00000000-0000-4000-8000-000000000098" }
        : publishedVersion;
    context = ownContributions({
      proposalCount: 21,
      nextPage: 1,
      eligibility: { canSubmit: false, requiresApproval: false },
      activeContribution:
        ownership === "missing projection" ? undefined : active,
      items: Array.from({ length: 20 }, (_, index) =>
        ownership === "missing projection" && index === 0
          ? active
          : {
              ...active,
              id: `00000000-0000-4000-8000-${String(index + 1).padStart(12, "0")}`,
              state: "withdrawn" as const,
              canWithdraw: false,
            },
      ),
    });
    detail.streamUrl = publishedVersion.url;
    detail.streamContributionId = publishedVersion.id;
    const user = userEvent.setup();

    // When
    await renderMatch();
    await screen.findByText("Home");
    await waitFor(() => expect(privateClient.isFetching()).toBe(0));

    const entry = await screen.findByRole("button", {
      name:
        ownership === "exact owner"
          ? "Modifier le lien"
          : "Gérer mes propositions",
    });

    // Then
    expect(!!screen.queryByRole("button", { name: "Modifier le lien" })).toBe(
      ownership === "exact owner",
    );
    expect(
      screen.queryByRole("button", { name: "Proposer un lien" }),
    ).not.toBeOnTheScreen();
    if (ownership === "exact owner") {
      expect(screen.queryByRole("link", { name: /^Regarder / })).toBeNull();
      expect(
        screen.queryByRole("button", { name: "Gérer mes propositions" }),
      ).toBeNull();
      expect(
        screen.queryByRole("button", { name: "Signaler ce lien" }),
      ).not.toBeOnTheScreen();
    } else {
      expect(
        screen.getByRole("link", { name: "Regarder le live" }),
      ).toBeOnTheScreen();
      expect(
        screen.getByRole("button", { name: "Signaler ce lien" }),
      ).toBeOnTheScreen();
    }

    // When
    await user.press(entry);

    // Then
    expect(mockPush).toHaveBeenCalledWith({
      pathname: "/matches/[matchId]/contributions",
      params: { matchId: detail.match.id },
    });
    expect(
      mockFetch.mock.calls.some(
        ([, init]) => init?.method === "POST" || init?.method === "PATCH",
      ),
    ).toBe(false);
  },
);

it("replaces the owner's action when a different account reads the same match", async () => {
  // Given
  detail.streamUrl = publishedVersion.url;
  detail.streamContributionId = publishedVersion.id;
  context = ownContributions({ proposalCount: 1, items: [publishedVersion] });
  await renderMatch();
  await screen.findByRole("button", { name: "Modifier le lien" });

  // When
  context = ownContributions();
  account = accountResponse({
    accountId: "00000000-0000-4000-8000-000000000002",
  });
  await act(() =>
    privateClient.refetchQueries({
      queryKey: getGetMyAccountQueryKey(),
      exact: true,
    }),
  );

  // Then
  await screen.findByRole("link", { name: "Regarder le live" });
  expect(
    screen.getByRole("button", { name: "Signaler ce lien" }),
  ).toBeEnabled();
  expect(screen.queryByRole("button", { name: "Modifier le lien" })).toBeNull();
  expect(
    screen.queryByRole("button", { name: "Gérer mes propositions" }),
  ).toBeNull();
});

it.each(["own", "other", "failure"] as const)(
  "waits for private ownership before exposing a contributed public action: %s",
  async (outcome) => {
    // Given: F03 already has the public URL while the original-account read remains in flight.
    context = ownContributions(
      outcome === "other"
        ? {}
        : { proposalCount: 1, activeContribution: publishedVersion },
    );
    const delayed = Promise.withResolvers<Response>();
    detail.streamUrl = publishedVersion.url;
    detail.streamContributionId = publishedVersion.id;
    let firstRead = true;
    mockFetch.mockImplementation((url) => {
      const path = new URL(String(url)).pathname;
      if (path.includes("/stream-contributions") && firstRead) {
        firstRead = false;
        return delayed.promise;
      }
      return respond(url);
    });
    const user = userEvent.setup();
    await renderMatch();
    await screen.findByRole("progressbar", {
      name: "Chargement de l’action du lien",
    });
    await waitFor(() => expect(firstRead).toBe(false));

    // Then: opening and editing both wait for the owner of the published version.
    expect(
      screen.queryByRole("link", { name: /^Regarder / }),
    ).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: "Modifier le lien" }),
    ).not.toBeOnTheScreen();

    // When
    await act(async () =>
      delayed.resolve(
        outcome === "failure"
          ? Response.json({ status: 500 }, { status: 500 })
          : Response.json(context),
      ),
    );

    // Then
    if (outcome === "failure") {
      expect(
        await screen.findByRole("button", { name: "Réessayer" }),
      ).toBeOnTheScreen();
      expect(
        screen.queryByRole("progressbar", {
          name: "Chargement de l’action du lien",
        }),
      ).not.toBeOnTheScreen();
      expect(
        screen.queryByRole("link", { name: /^Regarder / }),
      ).not.toBeOnTheScreen();
      expect(
        screen.queryByRole("button", { name: "Modifier le lien" }),
      ).not.toBeOnTheScreen();

      // When: the existing read-only retry establishes current ownership.
      await user.press(screen.getByRole("button", { name: "Réessayer" }));
    }

    // Then
    expect(
      await screen.findByRole(outcome === "other" ? "link" : "button", {
        name: outcome === "other" ? "Regarder le live" : "Modifier le lien",
      }),
    ).toBeOnTheScreen();
    expect(
      mockFetch.mock.calls.some(
        ([, init]) => init?.method === "POST" || init?.method === "PATCH",
      ),
    ).toBe(false);
  },
);

it.each(["guest", "professional"] as const)(
  "keeps the public opening independent of private ownership for %s",
  async (source) => {
    // Given
    mockAuth0.hasValidCredentials.mockResolvedValue(source !== "guest");
    const delayed = Promise.withResolvers<Response>();
    detail.streamUrl = "https://youtu.be/public";
    if (source === "guest") {
      detail.streamContributionId = "00000000-0000-4000-8000-000000000099";
    }
    let privateReads = 0;
    mockFetch.mockImplementation((url) => {
      const path = new URL(String(url)).pathname;
      if (path.includes("/stream-contributions")) {
        privateReads++;
        return delayed.promise;
      }
      return respond(url);
    });

    // When
    await renderMatch();

    // Then
    try {
      expect(
        await screen.findByRole("link", { name: "Regarder le live" }),
      ).toBeOnTheScreen();
      if (source === "professional") {
        await waitFor(() => expect(privateReads).toBe(1));
        expect(
          screen.queryByRole("button", { name: "Signaler ce lien" }),
        ).toBeNull();
      } else {
        expect(privateReads).toBe(0);
      }
      expect(
        screen.queryByRole("button", { name: "Modifier le lien" }),
      ).not.toBeOnTheScreen();
    } finally {
      await act(async () => delayed.resolve(Response.json(context)));
    }
  },
);

it.each([
  {
    condition: "failed native restoration",
    failure: new Error("Synthetic restoration unavailable"),
  },
  {
    condition: "expired credentials",
    failure: {
      code: "invalid_grant",
      message: "Synthetic expired credentials",
    },
  },
])(
  "preserves public contributed-link consultation after $condition",
  async ({ failure }) => {
    // Given: the real F05 SDK boundary cannot establish an authenticated private context.
    mockAuth0.getCredentials.mockRejectedValue(failure);
    detail.streamUrl = "https://youtu.be/public";
    detail.streamContributionId = "00000000-0000-4000-8000-000000000099";

    // When
    await renderMatch();

    // Then
    expect(
      await screen.findByRole("link", { name: "Regarder le live" }),
    ).toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: "Modifier le lien" }),
    ).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: "Proposer un lien" }),
    ).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("button", { name: "Gérer mes propositions" }),
    ).not.toBeOnTheScreen();
    expect(
      mockFetch.mock.calls.some(([url]) =>
        String(url).includes("/stream-contributions"),
      ),
    ).toBe(false);
    expect(mockPush).not.toHaveBeenCalled();
  },
);

it("routes the viewed contributed version to reporting independently of support", async () => {
  // Given
  detail.streamUrl = "https://youtu.be/viewed";
  detail.streamContributionId = "00000000-0000-4000-8000-000000000099";
  const user = userEvent.setup();
  await renderMatch();

  // When
  await user.press(
    await screen.findByRole("button", { name: "Signaler ce lien" }),
  );

  // Then
  expect(
    screen.queryByRole("button", { name: "Signaler un problème" }),
  ).not.toBeOnTheScreen();
  expect(mockPush).toHaveBeenCalledWith({
    pathname: "/matches/[matchId]/report-contribution",
    params: {
      matchId: detail.match.id,
      contributionId: detail.streamContributionId,
      contributionUrl: detail.streamUrl,
    },
  });
});
