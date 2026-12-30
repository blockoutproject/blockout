import {
  DocumentReader,
  documentRead,
  documentReaders,
  documentFiles,
  documentWrite,
} from "../test-support/native-document-files";
import { Stack, router } from "expo-router";
import { renderRouter } from "expo-router/testing-library";
import { useLayoutEffect } from "react";
import type { QueryClient } from "@tanstack/react-query";
import {
  act,
  cleanup,
  fireEvent,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import { Alert, AppState, Linking, Pressable, Text, View } from "react-native";
import Pdf from "react-native-pdf";
import {
  mockAuth0,
  credentialsFor,
} from "@/features/accounts/test-support/native-auth0";
import { accountResponse } from "@/features/accounts/test-support/account-response";
import { useAccountSession } from "@/features/accounts/current-account";
import {
  SupportGesture,
  SupportProvider,
  useSupportAccess,
} from "@/features/support";
import { shake } from "@/features/support/test-support/motion";
import { nativeAlertAction } from "@/shared/native/test-support/native-alert";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import {
  ConsultationProviders,
  consultationPublicClient,
} from "../test-support/consultation-providers";
import {
  consultationResponse,
  matchDetail,
  sportingId,
} from "../test-support/consultation-data";
import MatchRoute from "@/app/(ordinary)/(tabs)/(discovery,home,notifications,profile)/matches/[matchId]";
import MatchDocumentRoute from "@/app/(ordinary)/match-document";

jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
jest.mock("expo-sensors", () => ({
  Accelerometer: jest.requireActual("@/features/support/test-support/motion")
    .mockAccelerometer,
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
jest.mock("expo/fetch", () => ({
  fetch: (...args: unknown[]) => mockFetch(...args),
}));
jest.mock(
  "expo-file-system",
  () =>
    jest.requireActual("../test-support/native-document-files")
      .nativeDocumentFiles,
);
const mockFetch = jest.fn();
const onSupportOpen = jest.fn();
const originalState = AppState.currentState;
const environment = { ...process.env };
let client: QueryClient;
let publicClient: QueryClient;
let detail = matchDetail();

/** Captures the actual session-owned private Query client for current-authority rereads. */
function captureClient(current: QueryClient) {
  client = current;
}

/** Keep assistance in the parent stack and the native reader in the authorized visit. */
function renderPage() {
  return renderRouter(
    {
      _layout: () => (
        <ConsultationProviders
          publicClient={publicClient}
          onClient={captureClient}
        >
          <SupportProvider>
            <SupportGesture />
            <Stack />
          </SupportProvider>
        </ConsultationProviders>
      ),
      "(ordinary)/_layout": () => <Stack />,
      "(ordinary)/matches/[matchId]": () => (
        <>
          <SwitchAccount />
          <MatchRoute />
        </>
      ),
      "(ordinary)/match-document": MatchDocumentRoute,
      support: SupportRoute,
    },
    { initialUrl: `/matches/${sportingId}` },
  );
}

function informationSheet() {
  return screen.findByRole("link", { name: "Fiche d’information" });
}

/** Observe exactly what the form receives from the confirmed visit. */
function SupportRoute() {
  const { origin } = useSupportAccess();
  useLayoutEffect(() => {
    onSupportOpen(origin);
  }, [origin]);
  return <Text>Assistance</Text>;
}

/** Only the relevant Match identity and opening action reach the support form. */
async function reportAndCheckOrigin(action?: "stream" | "document") {
  await shake();
  await act(nativeAlertAction("Ouvrir"));
  await screen.findByText("Assistance");
  expect(onSupportOpen).toHaveBeenLastCalledWith({
    screen: "match",
    targetId: sportingId,
    action,
  });
}

/** Uses only synthetic generated HTTP results; no application hook or lifecycle is replaced. */
function reads(url: string) {
  if (url.includes("/documents/")) {
    return Promise.resolve(
      new Response("%PDF-1.7\nsynthetic\n%%EOF", {
        headers: { "Content-Type": "application/pdf" },
      }),
    );
  }
  if (url.endsWith("/accounts/me")) {
    return Promise.resolve(Response.json(accountResponse()));
  }
  return consultationResponse(url, detail);
}

const originalReader = Object.getOwnPropertyDescriptor(
  globalThis,
  "FileReader",
);

beforeEach(() => {
  AppState.currentState = "active";
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  Object.defineProperty(globalThis, "FileReader", {
    configurable: true,
    value: DocumentReader,
  });
  documentReaders.length = 0;
  documentRead.mockClear();
  jest.useFakeTimers();
  publicClient = consultationPublicClient();
  detail = {
    ...matchDetail(),
    venueName: "Gymnase fictif",
    documents: [
      {
        kind: "information",
        url: `/matches/${sportingId}/documents/information`,
      },
    ],
  };
  process.env.EXPO_PUBLIC_API_URL = "https://api.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_DOMAIN = "identity.example.invalid";
  process.env.EXPO_PUBLIC_AUTH0_CLIENT_ID = "test-client";
  mockAuth0.hasValidCredentials.mockResolvedValue(false);
  jest.mocked(initializeV2Installation).mockResolvedValue(undefined);
  mockFetch.mockReset().mockImplementation(reads);
  documentFiles.length = 0;
  documentWrite.mockReset();
  jest
    .mocked(Pdf)
    .mockImplementation((props) => (
      <View
        testID="native-pdf"
        onTouchEnd={() =>
          props.onError?.(new Error("Synthetic decoder failure"))
        }
      />
    ));
});
afterEach(async () => {
  AppState.currentState = originalState;
  if (originalReader) {
    Object.defineProperty(globalThis, "FileReader", originalReader);
  }
  await cleanup();
  client?.clear();
  publicClient.clear();
  await act(async () => jest.runOnlyPendingTimersAsync());
  jest.useRealTimers();
  process.env = { ...environment };
  jest.restoreAllMocks();
});

it.each([
  {
    venue: "with a known venue",
    venueName: "Gymnase fictif",
    category: "upcoming",
  },
  {
    venue: "without a known venue",
    venueName: undefined,
    category: "upcoming",
  },
  {
    venue: "after completion without a definitive result",
    venueName: "Gymnase fictif",
    category: "completed",
  },
] as const)(
  "opens the local-only PDF $venue and releases it when returning to the same match",
  async ({ venueName, category }) => {
    // Given
    detail.venueName = venueName;
    detail.match.category = category;
    const user = userEvent.setup();
    await renderPage();

    // When
    const sheet = await informationSheet();
    expect(
      screen.getByLabelText(`Lieu : ${venueName ?? "-"}`),
    ).toBeOnTheScreen();
    expect(screen.queryByRole("link", { name: /^Lieu :/ })).toBeNull();
    await user.press(sheet);
    await screen.findByTestId("native-pdf");

    // Then
    expect(jest.mocked(Pdf).mock.lastCall?.[0].source).toEqual({
      uri: documentFiles[0].uri,
    });
    expect(documentFiles[0].uri).toMatch(/^file:\/\/\//);
    expect(mockAuth0.getCredentials).not.toHaveBeenCalled();

    // When
    await user.press(
      screen.getByRole("button", { name: "Fermer le document" }),
    );

    // Then
    expect(screen.queryByTestId("native-pdf")).not.toBeOnTheScreen();
    expect(documentFiles[0].exists).toBe(false);
    expect(screen.getByText("Home")).toBeOnTheScreen();
  },
);

function publishFinalResult() {
  detail.match.category = "completed";
  detail.match.result = {
    state: "final",
    homeSets: 3,
    awaySets: 1,
    observedAt: "2026-10-25T18:00:00Z",
  };
  detail.documents.push(
    { kind: "scoresheet", url: `/matches/${sportingId}/documents/scoresheet` },
    { kind: "statistics", url: `/matches/${sportingId}/documents/statistics` },
  );
}

it("keeps all eligible PDFs distinct on the same completed match", async () => {
  // Given
  publishFinalResult();
  const user = userEvent.setup();
  await renderPage();

  for (const [kind, name] of [
    ["information", "Fiche d’information"],
    ["scoresheet", "Feuille de match"],
    ["statistics", "Statistiques"],
  ]) {
    // When
    await user.press(await screen.findByRole("link", { name }));

    // Then
    expect(await screen.findByRole("header", { name })).toBeOnTheScreen();
    expect(await screen.findByTestId("native-pdf")).toBeOnTheScreen();
    expect(mockFetch.mock.calls.map(([url]) => url)).toContain(
      `https://api.example.invalid/matches/${sportingId}/documents/${kind}`,
    );
    await user.press(
      screen.getByRole("button", { name: "Fermer le document" }),
    );
  }
});

it("closes a scoresheet on result withdrawal even if the reference remains", async () => {
  // Given
  publishFinalResult();
  const user = userEvent.setup();
  await renderPage();
  await user.press(
    await screen.findByRole("link", { name: "Feuille de match" }),
  );
  await screen.findByTestId("native-pdf");

  // When
  delete detail.match.result;
  await act(() =>
    client.invalidateQueries({ queryKey: [`/matches/${sportingId}`] }),
  );

  // Then
  await waitFor(() => expect(documentFiles[0].exists).toBe(false));
  expect(await informationSheet()).toBeOnTheScreen();
  expect(screen.queryByTestId("native-pdf")).not.toBeOnTheScreen();
  expect(screen.queryByRole("link", { name: "Feuille de match" })).toBeNull();
});

it("rejects a reader route for a document missing from the current match", async () => {
  // Given
  await renderPage();
  await informationSheet();

  // When
  await act(() =>
    router.push({
      pathname: "/match-document",
      params: { matchId: sportingId, kind: "scoresheet" },
    }),
  );

  // Then
  expect(await screen.findByText("Home")).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.some(([url]) => url.includes("/documents/")),
  ).toBe(false);
});

it("reports the open document over a prior stream failure and keeps its native reader mounted", async () => {
  // Given
  detail.streamUrl = "https://stream.example.invalid/current";
  jest.spyOn(Linking, "openURL").mockRejectedValue(new Error());
  await renderPage();
  await userEvent.press(
    await screen.findByRole("link", { name: "Regarder le live" }),
  );
  await userEvent.press(await informationSheet());
  const pdf = await screen.findByTestId("native-pdf");

  // When
  await reportAndCheckOrigin("document");
  expect(documentFiles[0].exists).toBe(true);
  await act(() => router.back());

  // Then
  expect(await screen.findByTestId("native-pdf")).toBe(pdf);
  expect(documentFiles).toHaveLength(1);
  await act(() => router.back());
  await waitFor(() => expect(documentFiles[0].exists).toBe(false));
  await reportAndCheckOrigin();
});

it("includes a failed stream action only until the next successful opening and never includes the URL", async () => {
  // Given
  detail.streamUrl = "https://stream.example.invalid/current";
  jest
    .spyOn(Linking, "openURL")
    .mockRejectedValueOnce(new Error())
    .mockResolvedValue(undefined);
  await renderPage();

  // When
  await userEvent.press(
    await screen.findByRole("link", { name: "Regarder le live" }),
  );

  // Then
  await reportAndCheckOrigin("stream");

  // When
  await act(() => router.back());
  await userEvent.press(
    await screen.findByRole("link", { name: "Regarder le live" }),
  );

  // Then
  await reportAndCheckOrigin();
});

it("keeps ordinary failure retry explicit and preserves the match reporting context", async () => {
  // Given
  const user = userEvent.setup();
  let pdfReads = 0;
  mockFetch.mockImplementation((url: string) =>
    url.includes("/documents/") && ++pdfReads === 1
      ? Promise.resolve(new Response(null, { status: 503 }))
      : reads(url),
  );
  await renderPage();

  // When
  await user.press(await informationSheet());
  await screen.findByRole("button", { name: "Réessayer" });
  await reportAndCheckOrigin("document");

  // Then
  await act(() => router.back());
  expect(pdfReads).toBe(1);
  await user.press(screen.getByRole("button", { name: "Réessayer" }));
  await waitFor(() => expect(documentFiles).toHaveLength(1));
  await act(() =>
    jest
      .mocked(Pdf)
      .mock.lastCall?.[0].onLoadComplete?.(1, documentFiles[0].uri, {
        width: 600,
        height: 800,
      }),
  );
  await screen.findByTestId("native-pdf");
  expect(pdfReads).toBe(2);
  expect(
    screen.queryByRole("button", { name: /Signaler un problème/ }),
  ).not.toBeOnTheScreen();
  expect(documentFiles[0].exists).toBe(true);
});

it.each(["initial", "retry"])(
  "keeps the %s attempt under assistance and cancels it when the reader closes",
  async (opening) => {
    // Given
    const user = userEvent.setup();
    const pending = Promise.withResolvers<Response>();
    let signal: AbortSignal | undefined;
    let documentReads = 0;
    mockFetch.mockImplementation((url: string, request: RequestInit) => {
      if (!url.includes("/documents/")) {
        return reads(url);
      }
      if (++documentReads === 1 && opening === "retry") {
        return Promise.resolve(new Response(null, { status: 503 }));
      }
      signal = request.signal ?? undefined;
      return pending.promise;
    });
    await renderPage();
    await user.press(await informationSheet());
    if (opening === "retry") {
      await user.press(
        await screen.findByRole("button", { name: "Réessayer" }),
      );
      expect(
        screen.getByRole("button", { name: "Réessayer", busy: true }),
      ).toBeDisabled();
    } else {
      expect(
        screen.getByRole("progressbar", { name: "Chargement du document" }),
      ).toBeOnTheScreen();
    }
    expect(
      screen.getByRole("button", { name: "Fermer le document" }),
    ).toBeEnabled();

    // When
    await reportAndCheckOrigin("document");
    await act(() => router.back());

    // Then
    expect(signal?.aborted).toBe(false);
    expect(documentReads).toBe(opening === "retry" ? 2 : 1);

    // When
    await user.press(
      screen.getByRole("button", { name: "Fermer le document" }),
    );
    await act(async () =>
      pending.resolve(await reads("/documents/information")),
    );

    // Then
    expect(signal?.aborted).toBe(true);
    expect(documentFiles).toHaveLength(0);
    expect(screen.queryByTestId("native-pdf")).not.toBeOnTheScreen();
    expect(screen.getByText("Home")).toBeOnTheScreen();
  },
);

it("releases a decoder failure before explicit retry", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage();
  await user.press(await informationSheet());
  const native = await screen.findByTestId("native-pdf");

  // When: the native renderer owns decode failure; no real PDF compatibility is claimed.
  await fireEvent(native, "touchEnd");

  // Then
  expect(
    await screen.findByRole("button", { name: "Réessayer" }),
  ).toBeOnTheScreen();
  expect(documentFiles[0].exists).toBe(false);
});

it("retains the reader card through a renewed failed download and native decode", async () => {
  // Given: transport and native callbacks are controlled; the file and reader owners are real.
  const user = userEvent.setup();
  const pending = Promise.withResolvers<Response>();
  mockFetch.mockImplementation((url: string) =>
    url.includes("/documents/")
      ? Promise.resolve(new Response(null, { status: 503 }))
      : reads(url),
  );
  await renderPage();
  await user.press(await informationSheet());
  await screen.findByRole("button", { name: "Réessayer" });
  mockFetch.mockImplementation((url: string) =>
    url.includes("/documents/") ? pending.promise : reads(url),
  );

  // When
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  expect(screen.getByRole("alert")).toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Réessayer", busy: true }),
  ).toBeDisabled();
  expect(
    screen.queryByRole("progressbar", { name: "Chargement du document" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Fermer le document" }),
  ).toBeEnabled();

  // When
  await act(() => pending.resolve(new Response(null, { status: 503 })));

  // Then
  expect(
    await screen.findByRole("button", { name: "Réessayer", busy: false }),
  ).toBeEnabled();
  expect(screen.getByRole("alert")).toBeOnTheScreen();

  // When: the next download succeeds, while the PDF decoder has not completed.
  mockFetch.mockImplementation(reads);
  await user.press(screen.getByRole("button", { name: "Réessayer" }));
  await waitFor(() => expect(documentFiles).toHaveLength(1));

  // Then
  expect(
    screen.getByRole("button", { name: "Réessayer", busy: true }),
  ).toBeDisabled();
  expect(screen.getByRole("alert")).toBeOnTheScreen();

  // When
  await act(() =>
    jest
      .mocked(Pdf)
      .mock.lastCall?.[0].onLoadComplete?.(1, documentFiles[0].uri, {
        width: 600,
        height: 800,
      }),
  );

  // Then
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  expect(screen.getByTestId("native-pdf")).toBeOnTheScreen();
});

it("releases a refused document under assistance without closing the form or reopening after recovery", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage();
  await user.press(await informationSheet());
  await screen.findByTestId("native-pdf");
  await reportAndCheckOrigin("document");
  mockFetch.mockImplementation((url: string) =>
    url.endsWith(`/matches/${sportingId}`)
      ? Promise.resolve(new Response(null, { status: 404 }))
      : reads(url),
  );

  // When
  await act(() =>
    client.invalidateQueries({ queryKey: [`/matches/${sportingId}`] }),
  );

  // Then
  await waitFor(() => expect(documentFiles[0].exists).toBe(false));
  expect(screen.getByText("Assistance")).toBeOnTheScreen();
  await act(() => router.back());
  expect(screen.queryByTestId("native-pdf")).not.toBeOnTheScreen();
  mockFetch.mockImplementation(reads);
  await act(() =>
    client.invalidateQueries({ queryKey: [`/matches/${sportingId}`] }),
  );
  await screen.findByText("Home");
  expect(screen.queryByTestId("native-pdf")).not.toBeOnTheScreen();
});

/** An explicit SDK account switch exercises the real private-tree replacement. */
function SwitchAccount() {
  const session = useAccountSession();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel="Switch account"
      onPress={() => void session.signIn("document-test")}
    >
      <Text>Switch account</Text>
    </Pressable>
  );
}

it("cancels a pending PDF when the SDK principal replaces the private tree", async () => {
  // Given
  const pending = Promise.withResolvers<Response>();
  let signal: AbortSignal | undefined;
  mockAuth0.hasValidCredentials.mockResolvedValue(true);
  mockAuth0.getCredentials.mockResolvedValue(credentialsFor("auth0|first"));
  mockAuth0.webAuth.mockResolvedValue(credentialsFor("auth0|second"));
  mockAuth0.saveCredentials.mockResolvedValue(undefined);
  mockFetch.mockImplementation((url: string, request: RequestInit) => {
    if (!url.includes("/documents/")) {
      return reads(url);
    }
    signal = request.signal ?? undefined;
    return pending.promise;
  });
  const user = userEvent.setup();
  await renderPage();
  await user.press(await informationSheet());

  // When
  mockAuth0.getCredentials.mockResolvedValue(credentialsFor("auth0|second"));
  await user.press(
    screen.getByRole("button", {
      name: "Switch account",
      includeHiddenElements: true,
    }),
  );
  await act(async () => pending.resolve(await reads("/documents/information")));

  // Then
  await waitFor(() => expect(signal?.aborted).toBe(true));
  expect(documentFiles).toHaveLength(0);
  expect(screen.queryByTestId("native-pdf")).not.toBeOnTheScreen();
});

it("releases the original file when navigation selects another match without automatically opening its document", async () => {
  // Given
  const user = userEvent.setup();
  await renderPage();
  await user.press(await informationSheet());
  await screen.findByTestId("native-pdf");
  const otherId = "00000000-0000-4000-8000-000000000260";
  detail = {
    ...detail,
    venueName: "Autre gymnase",
    match: { ...detail.match, id: otherId },
    documents: [
      { kind: "information", url: `/matches/${otherId}/documents/information` },
    ],
  };

  // When
  await act(() =>
    router.replace({
      pathname: "/matches/[matchId]",
      params: { matchId: otherId },
    }),
  );

  // Then
  await screen.findByLabelText("Lieu : Autre gymnase");
  expect(
    screen.getByRole("link", { name: "Fiche d’information" }),
  ).toBeOnTheScreen();
  expect(documentFiles[0].exists).toBe(false);
  expect(screen.queryByTestId("native-pdf")).not.toBeOnTheScreen();
});
