import type { PropsWithChildren } from "react";
import { Alert, Text } from "react-native";
import { router, Stack } from "expo-router";
import { renderRouter } from "expo-router/testing-library";
import { QueryClientProvider, useQueryClient } from "@tanstack/react-query";
import {
  act,
  cleanup,
  fireEvent,
  renderHook,
  screen,
  userEvent,
  waitFor,
  within,
} from "@testing-library/react-native";
import {
  getGetCurrentAnnouncementQueryKey,
  getGetMyAccountQueryKey,
} from "../../../../.generated/mobile";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import { AccountSessionProvider } from "@/features/accounts/session/account-session-provider";
import { accountResponse } from "@/features/accounts/test-support/account-response";
import {
  credentialsFor,
  mockAuth0,
} from "@/features/accounts/test-support/native-auth0";
import { applicationAccessResponse } from "@/shared/api/test-support/application-access";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import "@/shared/native/test-support/tab-view-native";
import { nativeAlertAction } from "@/shared/native/test-support/native-alert";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AnnouncementEditorScreen } from "../screens/editor-screen";
import { AnnouncementOverviewScreen } from "../screens/overview-screen";
import { AnnouncementHistoryScreen } from "../screens/history-screen";
import {
  useAnnouncementActions,
  useAnnouncementDraft,
  useAnnouncementOverview,
  useEditableAnnouncement,
  useOperatorImage,
  useRemoveAnnouncement,
} from "../api/administration";
import { useCurrentAnnouncement } from "../api/reader";

jest.mock("@/features/onboarding/initialize-v2-installation", () => ({
  initializeV2Installation: jest.fn(),
}));
jest.mock("react-native-auth0", () => {
  jest.requireActual("react-native").NativeModules.A0Auth0 = jest.requireActual(
    "@/features/accounts/test-support/native-auth0",
  ).mockAuth0;
  return jest.requireActual("react-native-auth0");
});
jest.mock("@/shared/images/delete-owned-image", () => ({
  deleteOwnedImage: jest.fn(),
}));
jest.mock("react-native-keyboard-controller", () =>
  jest.requireActual("react-native-keyboard-controller/jest"),
);
jest.mock("expo/fetch", () => ({
  fetch: (url: string, init: RequestInit) => mockFetch(url, init),
}));

const mockFetch = jest.fn<Promise<Response>, [string, RequestInit]>();
const historyRead = jest.fn<Promise<Response>, [string | null]>();
const environment = { ...process.env };
const client = createQueryClient();
const imageId = "00000000-0000-4000-8000-000000000022";
const overviewPath = "/administration/announcements";
const editorPath = `${overviewPath}/editor`;
const draftPath = `${overviewPath}/draft`;
const id = "00000000-0000-4000-8000-000000000033";
const publicationPath = `${overviewPath}/${id}`;
const coverId = "00000000-0000-4000-8000-000000000034";
const coverPath = `${overviewPath}/images/${coverId}`;
const imagePath = `${overviewPath}/images/${imageId}`;
const next = {
  id: "00000000-0000-4000-8000-000000000035",
  label: "Stage",
  startsAt: "2026-06-11T22:00:00Z",
  endsAt: "2026-06-12T22:00:00Z",
  cover: { id: coverId, url: coverPath, width: 200, height: 140 },
};
const scheduledPath = `${overviewPath}/${next.id}`;
const scheduled = {
  ...next,
  stage: "scheduled",
  message: { wordingMode: "shared", title: next.label, images: [next.cover] },
};
const live = {
  id,
  startsAt: "2026-06-08T22:00:00Z",
  endsAt: "2026-06-11T22:00:00Z",
  message: { wordingMode: "shared" as const, images: [], title: "En ligne" },
};
const publication = { ...live, stage: "active" as const };
const overview = {
  today: "2026-06-10",
  hasDraft: true,
  active: {
    ...live,
    totals: { automaticDisplays: 8, voluntaryOpenings: 0, linkClicks: 2 },
  },
  scheduled: [next],
};
const draft = {
  startDate: overview.today,
  endDate: "2026-06-12",
  message: { wordingMode: "shared", images: [], title: "Nouvelle" },
};

function Providers({ children }: PropsWithChildren) {
  return (
    <QueryClientProvider client={client}>
      <ApplicationAccessProvider>
        <AccountSessionProvider>{children}</AccountSessionProvider>
      </ApplicationAccessProvider>
    </QueryClientProvider>
  );
}

function requests() {
  return mockFetch.mock.calls.map(([url, init]) => {
    const { pathname, search } = new URL(url);
    return [init.method, pathname + search];
  });
}

async function submittedMetadata(request: RequestInit) {
  const form = request.body as FormData;
  const metadata = form.get("metadata") as Blob;
  return JSON.parse(await metadata.text());
}

function useEditor() {
  return {
    client: useQueryClient(),
    overview: useAnnouncementOverview(),
    draft: useAnnouncementDraft(),
    actions: useAnnouncementActions(),
  };
}

beforeEach(() => {
  Object.assign(process.env, {
    EXPO_PUBLIC_AUTH0_DOMAIN: "identity.example.invalid",
    EXPO_PUBLIC_AUTH0_CLIENT_ID: "mobile-test",
    EXPO_PUBLIC_API_URL: "https://api.example.invalid",
  });
  mockAuth0.hasValidCredentials.mockResolvedValue(true);
  mockAuth0.getCredentials.mockResolvedValue(credentialsFor("auth0|operator"));
  historyRead.mockReset();
  mockFetch.mockReset().mockImplementation(async (url) => {
    switch (new URL(url).pathname) {
      case "/application-access":
        return Response.json(applicationAccessResponse());
      case "/accounts/me":
        return Response.json(
          accountResponse({ permissions: { manageAnnouncements: true } }),
        );
      case overviewPath:
        return Response.json(overview);
      case draftPath:
        return Response.json({ draft });
      case scheduledPath:
        return Response.json(scheduled);
      case publicationPath:
        return Response.json(publication);
      case `${overviewPath}/history`:
        return historyRead(new URL(url).searchParams.get("cursor"));
      case coverPath:
        return new Response(null, { status: 404 });
      case imagePath:
        return new Response(null, { status: 403 });
      default:
        throw new Error("Unexpected request");
    }
  });
});

afterEach(async () => {
  await cleanup();
  client.clear();
  jest.restoreAllMocks();
  process.env = { ...environment };
});

it("withdraws the draft and schedule on private media refusal, even during refresh", async () => {
  const { result, rerender } = await renderHook(
    (url: string) => ({
      ...useEditor(),
      image: useOperatorImage({ id: imageId, width: 10, height: 20, url }),
    }),
    { wrapper: Providers, initialProps: "https://other.invalid" + imagePath },
  );
  await waitFor(() => expect(result.current.draft.data?.draft).toEqual(draft));
  expect(result.current.overview.data).toEqual(overview);
  expect(mockFetch.mock.calls.some(([url]) => url.endsWith(imagePath))).toBe(
    false,
  );

  const refresh = Promise.withResolvers<Response>();
  mockFetch.mockClear().mockReturnValueOnce(refresh.promise);
  const pending = result.current.overview.refetch();
  await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));
  await rerender(imagePath);
  await waitFor(() =>
    expect(result.current.draft.error).toMatchObject({ status: 403 }),
  );
  await act(async () => {
    refresh.resolve(Response.json(overview));
    await pending;
  });

  expect(result.current.draft.data).toBeUndefined();
  expect(result.current.overview.data).toBeUndefined();
  expect(result.current.overview.error).toMatchObject({ status: 403 });
});

function renderAdministration(initialUrl: string) {
  return renderRouter(
    {
      _layout: () => <Stack />,
      "administration/announcements/_layout": () => <Stack />,
      "administration/announcements/index": AnnouncementOverviewScreen,
      "administration/announcements/editor": () => <AnnouncementEditorScreen />,
      "administration/announcements/history": AnnouncementHistoryScreen,
      support: () => <Text>Assistance</Text>,
    },
    {
      initialUrl,
      wrapper: ({ children }) => (
        <Providers>
          <ThemeProvider>
            <ActionFeedbackProvider scopeKey="editor">
              {children}
            </ActionFeedbackProvider>
          </ThemeProvider>
        </Providers>
      ),
    },
  );
}

async function renderEditor() {
  await renderAdministration(overviewPath);
  await userEvent.press(
    await screen.findByRole("button", { name: "Reprendre le brouillon" }),
  );
}

it("saves once beneath support and ignores a late discard confirmation", async () => {
  // Given the operator edits a draft in its own stack.
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await renderEditor();
  await user.type(await screen.findByLabelText("Titre"), " version");
  const save = screen.getByRole("button", { name: "Enregistrer le brouillon" });
  const receipt = Promise.withResolvers<Response>();
  mockFetch.mockClear().mockReturnValueOnce(receipt.promise);

  // When two native events precede validation, then support covers the pending save.
  await act(() => {
    save.props.onClick({ nativeEvent: {} });
    save.props.onClick({ nativeEvent: {} });
  });
  await waitFor(() => expect(save).toBeBusy());
  await act(() => router.back());
  const leave = nativeAlertAction("Abandonner");
  await act(() => router.push("/support"));
  await screen.findByText("Assistance");
  await act(async () => receipt.resolve(Response.json(draft)));
  await screen.findByRole("alert", { name: "Brouillon enregistré." });
  await act(leave);

  // Then closing support reveals the overview, with no second save or discard.
  expect(screen.getByText("Assistance")).toBeVisible();
  expect(requests().filter(([method]) => method === "PUT")).toEqual([
    ["PUT", draftPath],
  ]);
  await act(() => router.back());
  expect(screen).toHavePathname(overviewPath);
  expect(Alert.alert).toHaveBeenCalledTimes(1);
});

it("closes only the saved announcement when another editor covers it in the same stack", async () => {
  // Given a direct editor visit with no previous overview.
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await renderAdministration(editorPath);
  await user.type(await screen.findByLabelText("Titre"), " A");
  const receipt = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(receipt.promise);
  const save = screen.getByRole("button", { name: "Enregistrer le brouillon" });
  await user.press(save);
  await waitFor(() => expect(save).toBeBusy());

  // When
  await act(() => router.push(editorPath));
  await user.type(await screen.findByLabelText("Titre"), " B");
  await act(() => receipt.resolve(Response.json(draft)));
  await screen.findByRole("alert", { name: "Brouillon enregistré." });

  // Then
  expect(Alert.alert).not.toHaveBeenCalled();
  expect(screen.getByLabelText("Titre")).toHaveDisplayValue("Nouvelle B");
  await act(() => router.back());
  await act(nativeAlertAction("Abandonner"));
  expect(screen).toHavePathname(overviewPath);
});

it("leaves a replacement editor open when the abandoned editor's save succeeds", async () => {
  // Given
  jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await renderEditor();
  await user.type(await screen.findByLabelText("Titre"), " A");
  const receipt = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(receipt.promise);
  const save = screen.getByRole("button", { name: "Enregistrer le brouillon" });
  await user.press(save);
  await waitFor(() => expect(save).toBeBusy());

  // When the operator abandons the first visit and starts another before the response.
  await act(() => router.back());
  await act(nativeAlertAction("Abandonner"));
  await user.press(
    await screen.findByRole("button", { name: "Reprendre le brouillon" }),
  );
  await user.type(await screen.findByLabelText("Titre"), " B");
  await act(async () => receipt.resolve(Response.json(draft)));

  // Then
  expect(screen.getByLabelText("Titre")).toHaveDisplayValue("Nouvelle B");
  expect(screen.queryByText("Brouillon enregistré.")).toBeNull();
});

it("checks scheduled overlaps first and sends only the replacement confirmed after cancellation", async () => {
  // Given the shared draft overlaps Stage by a day.
  const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await renderEditor();
  const publish = await screen.findByRole("button", {
    name: "Publier maintenant",
  });
  const save = screen.getByRole("button", { name: "Enregistrer le brouillon" });
  expect(save).toBeDisabled();
  mockFetch.mockClear();
  await user.press(publish);
  expect(
    await screen.findByRole("alert", { name: /chevauchent.*Stage/ }),
  ).toBeVisible();
  expect(alert).not.toHaveBeenCalled();

  // When the operator shortens the period and cancels the first confirmation.
  const end = screen.getByLabelText("Fin incluse");
  await user.clear(end);
  await user.type(end, "11062026");
  expect(end).toHaveDisplayValue("11/06/2026");
  expect(screen.queryByRole("alert")).toBeNull();
  await user.press(publish);
  await user.press(publish);
  expect(alert).toHaveBeenCalledTimes(1);
  expect(alert.mock.lastCall?.[1]).toMatch(/En ligne.*Nouvelle/);
  await act(nativeAlertAction("Annuler"));
  expect(screen).toHavePathname(editorPath);
  expect(mockFetch).not.toHaveBeenCalled();

  // Then only the newly confirmed content is sent, once, before the schedule refreshes.
  const title = screen.getByLabelText("Titre");
  await user.paste(title, "Tournoi");
  expect(save).toBeEnabled();
  await user.press(publish);
  expect(alert).toHaveBeenCalledTimes(2);
  expect(alert.mock.lastCall?.[1]).toMatch(/En ligne.*Tournoi/);
  expect(mockFetch).not.toHaveBeenCalled();
  const receipt = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(receipt.promise);
  await act(nativeAlertAction("Remplacer et publier"));
  await waitFor(() => expect(publish).toBeBusy());
  expect(publish).toBeDisabled();
  expect(title).toBeDisabled();
  expect(save).toBeDisabled();
  await user.press(publish);
  expect(requests()).toEqual([["POST", overviewPath]]);
  expect(screen).toHavePathname(editorPath);
  expect(await submittedMetadata(mockFetch.mock.calls[0][1])).toMatchObject({
    expectedActiveId: live.id,
    startDate: overview.today,
    endDate: "2026-06-11",
    message: { title: "Tournoi" },
  });

  const replacement = {
    id: "00000000-0000-4000-8000-000000000036",
    startsAt: "2026-06-10T12:00:00Z",
    endsAt: "2026-06-11T22:00:00Z",
    message: { ...draft.message, title: "Tournoi" },
  };
  mockFetch.mockResolvedValueOnce(
    Response.json({
      ...overview,
      hasDraft: false,
      active: {
        ...replacement,
        totals: { automaticDisplays: 0, voluntaryOpenings: 0, linkClicks: 0 },
      },
    }),
  );
  await act(async () =>
    receipt.resolve(
      Response.json({ ...replacement, stage: "active" }, { status: 201 }),
    ),
  );
  await waitFor(() => expect(screen).toHavePathname(overviewPath));
  await waitFor(() =>
    expect(requests()).toEqual([
      ["POST", overviewPath],
      ["GET", overviewPath],
    ]),
  );
});

it("discards only the shared draft after explicit confirmation", async () => {
  // Given
  const user = userEvent.setup();
  const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
  await renderEditor();
  const discard = await screen.findByRole("button", {
    name: "Supprimer le brouillon",
  });
  mockFetch.mockClear();

  // When
  await user.press(discard);
  await act(nativeAlertAction("Annuler"));
  expect(screen.getByLabelText("Titre")).toHaveDisplayValue(
    draft.message.title,
  );
  expect(screen).toHavePathname(editorPath);
  await user.press(discard);
  expect(alert).toHaveBeenCalledTimes(2);
  expect(mockFetch).not.toHaveBeenCalled();
  mockFetch
    .mockResolvedValueOnce(new Response(null, { status: 204 }))
    .mockResolvedValueOnce(Response.json({ ...overview, hasDraft: false }));
  await act(nativeAlertAction("Supprimer"));

  // Then
  await waitFor(() => expect(screen).toHavePathname(overviewPath));
  await waitFor(() =>
    expect(requests()).toEqual([
      ["DELETE", draftPath],
      ["GET", overviewPath],
    ]),
  );
});

it("keeps an incomplete draft after a lost response and submits only an explicit correction", async () => {
  // Given the operator saves incomplete wording and a partial link.
  const user = userEvent.setup();
  await renderEditor();
  const title = await screen.findByLabelText("Titre");
  mockFetch.mockClear();
  await user.clear(title);
  const url = screen.getByLabelText("Adresse du lien (facultatif)");
  await user.type(url, "https://");
  const save = screen.getByRole("button", { name: "Enregistrer le brouillon" });
  expect(mockFetch).not.toHaveBeenCalled();
  mockFetch.mockRejectedValueOnce(new Error("Lost response"));
  await user.press(save);
  expect(
    await screen.findByRole("alert", { name: /Une erreur est survenue/ }),
  ).toBeVisible();
  expect(save).toBeEnabled();
  expect(requests()).toEqual([["PUT", draftPath]]);
  expect(await submittedMetadata(mockFetch.mock.calls[0][1])).toMatchObject({
    message: { title: "", url: "https://" },
  });

  // When a refresh returns a different shared draft.
  const read = Promise.withResolvers<Response>();
  mockFetch
    .mockClear()
    .mockImplementation(async (endpoint) =>
      new URL(endpoint).pathname === draftPath
        ? read.promise
        : Response.json(overview),
    );
  const refresh = screen.getByLabelText("Actualiser les données");
  await fireEvent(refresh, "refresh");
  await waitFor(() => expect(refresh).toBeBusy());
  await act(async () =>
    read.resolve(
      Response.json({
        draft: {
          ...draft,
          message: { ...draft.message, title: "Autre brouillon" },
        },
      }),
    ),
  );
  await waitFor(() => expect(refresh).not.toBeBusy());

  // Then refresh only reads, and editing resumes from the local values.
  expect(requests().sort()).toEqual([
    ["GET", overviewPath],
    ["GET", draftPath],
  ]);
  expect(screen).toHavePathname(editorPath);
  expect(title).toHaveDisplayValue("");
  expect(url).toHaveDisplayValue("https://");
  mockFetch.mockClear();
  await user.type(url, "club.example");
  expect(mockFetch).not.toHaveBeenCalled();
  const message = { ...draft.message, title: "", url: "https://club.example" };
  mockFetch.mockResolvedValueOnce(Response.json({ ...draft, message }));
  await user.press(save);
  await waitFor(() => expect(screen).toHavePathname(overviewPath));
  await waitFor(() =>
    expect(requests()).toEqual([
      ["PUT", draftPath],
      ["GET", overviewPath],
    ]),
  );
  expect(await submittedMetadata(mockFetch.mock.calls[0][1])).toMatchObject({
    message,
  });
});

it("retries each failed editor read before restoring the unsaved wording", async () => {
  // Given both the schedule and draft refreshes fail.
  const user = userEvent.setup();
  await renderAdministration(editorPath);
  const label = "Sous-texte (facultatif)";
  await user.type(await screen.findByLabelText(label), "Modifié");
  mockFetch
    .mockResolvedValueOnce(new Response(null, { status: 400 }))
    .mockResolvedValueOnce(new Response(null, { status: 400 }));
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");
  const retry = await screen.findByRole("button", { name: "Réessayer" });
  expect(screen.queryByLabelText(label)).toBeNull();
  expect(
    screen.queryByRole("button", { name: "Enregistrer le brouillon" }),
  ).toBeNull();
  mockFetch.mockClear();

  // When the schedule recovers but the draft is still unavailable.
  await user.press(retry);
  expect(requests()).toEqual([["GET", overviewPath]]);
  expect(screen.queryByLabelText(label)).toBeNull();
  await user.press(
    await screen.findByRole("button", { name: "Réessayer", disabled: false }),
  );

  // Then both retries have read only the failing resource.
  expect(await screen.findByLabelText(label)).toHaveDisplayValue("Modifié");
  expect(requests()).toEqual([
    ["GET", overviewPath],
    ["GET", draftPath],
  ]);
});

const change = {
  id,
  data: {
    metadata: {
      expectedStage: publication.stage,
      message: { ...publication.message, title: "Correction" },
      endDate: "2026-06-12",
    },
  },
};

it("replaces a pending first public read after a correction", async () => {
  // Given the active reader has no cached publication yet.
  jest.spyOn(Date, "now").mockReturnValue(Date.parse(overview.today));
  const { result, rerender } = await renderHook(
    (enabled: boolean) => ({
      target: useEditableAnnouncement(id),
      actions: useAnnouncementActions(),
      reader: useCurrentAnnouncement(enabled).query,
    }),
    { wrapper: Providers, initialProps: false },
  );
  await waitFor(() => expect(result.current.target.data).toEqual(publication));
  const pending = Promise.withResolvers<Response>();
  mockFetch.mockClear().mockReturnValueOnce(pending.promise);
  await rerender(true);
  expect(requests()).toEqual([["GET", "/announcements/current"]]);

  // When the correction is accepted before the original read completes.
  const message = change.data.metadata.message;
  const corrected = { id, message, endsAt: "2026-06-12T22:00:00Z" };
  mockFetch
    .mockResolvedValueOnce(Response.json({ ...publication, ...corrected }))
    .mockResolvedValueOnce(Response.json({ announcement: corrected }));
  await act(async () => {
    await result.current.actions.change.mutateAsync(change);
    pending.resolve(Response.json({}));
  });

  // Then the reader receives the correction without waiting for navigation.
  await waitFor(() =>
    expect(result.current.reader.data?.announcement).toEqual(corrected),
  );
});

it("retries a correction only on demand and keeps a failed refresh separate from the accepted change", async () => {
  const { result } = await renderHook(
    () => ({
      ...useEditor(),
      target: useEditableAnnouncement(id),
    }),
    { wrapper: Providers },
  );
  await waitFor(() => expect(result.current.target.data).toEqual(publication));
  const current = [...getGetCurrentAnnouncementQueryKey(), undefined];
  const cache = result.current.client;
  cache.setQueryData(current, {});
  mockFetch.mockClear().mockRejectedValueOnce(new Error("Lost response"));
  await act(async () => {
    await expect(
      result.current.actions.change.mutateAsync(change),
    ).rejects.toMatchObject({ kind: "network" });
  });
  expect(mockFetch).toHaveBeenCalledTimes(1);
  expect(cache.getQueryState(current)?.isInvalidated).toBe(false);

  mockFetch
    .mockResolvedValueOnce(
      Response.json({ ...publication, message: change.data.metadata.message }),
    )
    .mockResolvedValueOnce(new Response(null, { status: 400 }));
  await act(async () => {
    await result.current.actions.change.mutateAsync(change);
  });
  await waitFor(() => expect(result.current.overview.isError).toBe(true));
  expect(result.current.actions.change.isSuccess).toBe(true);
  expect(cache.getQueryState(current)?.isInvalidated).toBe(true);
  expect(result.current.draft.data?.draft).toEqual(draft);
  expect(requests()).toEqual([
    ["PUT", publicationPath],
    ["PUT", publicationPath],
    ["GET", overviewPath],
  ]);
});

it.each(["scheduled", "active"] as const)(
  "removes only the requested %s publication",
  async (stage) => {
    const { result } = await renderHook(
      () => ({
        overview: useAnnouncementOverview(),
        remove: useRemoveAnnouncement(),
      }),
      { wrapper: Providers },
    );
    await waitFor(() => expect(result.current.overview.data).toEqual(overview));
    mockFetch
      .mockClear()
      .mockResolvedValueOnce(new Response(null, { status: 204 }));
    await act(async () => {
      await result.current.remove.mutateAsync({ id, stage });
    });
    await waitFor(() =>
      expect(requests()).toEqual([
        ["DELETE", `${publicationPath}?stage=${stage}`],
        ["GET", overviewPath],
      ]),
    );
  },
);

it("does not discard a draft if the same principal changes accounts during credential preparation", async () => {
  const { result } = await renderHook(useEditor, { wrapper: Providers });
  await waitFor(() => expect(result.current.draft.data?.draft).toEqual(draft));
  mockAuth0.getCredentials.mockImplementationOnce(async () => {
    result.current.client.setQueryData(
      getGetMyAccountQueryKey(),
      accountResponse({
        accountId: "00000000-0000-4000-8000-000000000002",
        permissions: { manageAnnouncements: true },
      }),
    );
    return credentialsFor("auth0|operator");
  });
  await act(async () => {
    await expect(
      result.current.actions.discard.mutateAsync(),
    ).rejects.toMatchObject({ kind: "cancelled" });
  });
  expect(
    mockFetch.mock.calls.some(([, init]) => init.method === "DELETE"),
  ).toBe(false);
});

const ended = {
  id: "00000000-0000-4000-8000-000000000031",
  label: "Calendrier",
  startsAt: "2026-06-10T09:00:00Z",
  endsAt: "2026-06-10T12:15:00Z",
  totals: { automaticDisplays: 1, voluntaryOpenings: 1, linkClicks: 2 },
};

it("loads only the cover until selection and retries a failed scheduled preview in place", async () => {
  // Given the scheduled summary is available but its cover returns 404.
  const user = userEvent.setup();
  mockFetch.mockClear();
  await renderAdministration(overviewPath);

  await screen.findByRole("image", { name: "Image indisponible" });
  const reads = requests();
  expect(reads).toContainEqual(["GET", coverPath]);
  expect(reads).not.toContainEqual(["GET", scheduledPath]);
  expect(
    screen.getByRole("button", { name: /^Annuler la programmation - Stage,/ }),
  ).toBeEnabled();

  // When the detail request fails and the operator retries it.
  mockFetch
    .mockClear()
    .mockResolvedValueOnce(new Response(null, { status: 400 }));
  await user.press(screen.getByRole("button", { name: /^Stage,/ }));
  const retryButton = await screen.findByRole("button", { name: "Réessayer" });
  expect(requests()).toEqual([["GET", scheduledPath]]);
  const retry = Promise.withResolvers<Response>();
  mockFetch.mockReturnValueOnce(retry.promise);
  await user.press(retryButton);

  // Then only the retry is busy, and the recovered preview has no editing actions.
  await screen.findByRole("button", { name: "Réessayer", busy: true });
  expect(screen.getAllByRole("button", { busy: true })).toHaveLength(1);
  expect(requests()).toEqual([
    ["GET", scheduledPath],
    ["GET", scheduledPath],
  ]);
  await act(async () => retry.resolve(Response.json(scheduled)));
  expect(await screen.findByRole("header", { name: next.label })).toBeVisible();
  const preview = within(screen.getByTestId("announcement-modal"));
  expect(preview.getByRole("button", { name: "Compris" })).toBeDisabled();
  expect(preview.queryByRole("button", { name: /^Modifier/ })).toBeNull();
  expect(
    preview.queryByRole("button", { name: /^Annuler la programmation/ }),
  ).toBeNull();
});

it("retries an initial history error, reloads empty results and refreshes the totals", async () => {
  // Given
  const user = userEvent.setup();
  historyRead
    .mockResolvedValueOnce(new Response(null, { status: 400 }))
    .mockResolvedValueOnce(Response.json({ items: [] }))
    .mockResolvedValueOnce(Response.json({ items: [ended] }))
    .mockResolvedValueOnce(
      Response.json({
        items: [{ ...ended, totals: { ...ended.totals, linkClicks: 3 } }],
      }),
    );
  await renderAdministration(`${overviewPath}/history`);

  // When
  const back = await screen.findByRole("button", { name: "Retour" });
  await user.press(await screen.findByRole("button", { name: "Réessayer" }));
  expect(await screen.findByText("Aucune annonce terminée")).toBeOnTheScreen();
  await user.press(screen.getByRole("button", { name: "Actualiser" }));

  // Then
  await screen.findByRole("header", { name: ended.label });
  await fireEvent(screen.getByTestId("announcement-history"), "ready");
  expect(screen.getByText(/de 11:00 à 14:15/)).toBeOnTheScreen();
  expect(screen.getByLabelText("Affichages automatiques, 1")).toBeOnTheScreen();
  expect(screen.getByLabelText("Ouvertures volontaires, 1")).toBeOnTheScreen();
  expect(screen.getByLabelText("Clics sur le lien, 2")).toBeOnTheScreen();
  expect(screen.queryByRole("image")).toBeNull();

  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");
  expect(await screen.findByLabelText("Clics sur le lien, 3")).toBeVisible();
  expect(screen.getByRole("button", { name: "Retour" })).toBe(back);
  expect(screen.getByRole("header", { name: "Historique" })).toBeVisible();
  expect(screen.getByRole("header", { name: ended.label })).toBeVisible();
  expect(screen.queryByLabelText("Clics sur le lien, 2")).toBeNull();
});

it("withdraws the loaded history when the next page is forbidden", async () => {
  historyRead
    .mockResolvedValueOnce(
      Response.json({ items: [ended], nextCursor: "older" }),
    )
    .mockResolvedValueOnce(new Response(null, { status: 403 }));
  await renderAdministration(`${overviewPath}/history`);
  await screen.findByText(ended.label);
  await fireEvent(screen.getByTestId("announcement-history"), "endReached");
  await waitFor(() => expect(screen.queryByText(ended.label)).toBeNull());
  expect(screen.queryByLabelText("Clics sur le lien, 2")).toBeNull();
  expect(historyRead.mock.calls).toEqual([[null], ["older"]]);
});

it("keeps the list and retries only the failed cursor before appending older results", async () => {
  // Given
  const older = {
    ...ended,
    id: "00000000-0000-4000-8000-000000000032",
    label: "Stage",
    totals: { automaticDisplays: 0, voluntaryOpenings: 0, linkClicks: 0 },
    cover: next.cover,
    startsAt: "2026-05-30T22:00:00Z",
    endsAt: "2026-06-01T22:00:00Z",
  };
  historyRead
    .mockResolvedValueOnce(
      Response.json({ items: [ended], nextCursor: "older" }),
    )
    .mockResolvedValueOnce(new Response(null, { status: 400 }))
    .mockResolvedValueOnce(Response.json({ items: [older] }));
  await renderAdministration(`${overviewPath}/history`);
  const title = await screen.findByRole("header", { name: ended.label });
  const list = screen.getByTestId("announcement-history");
  await fireEvent(list, "ready");
  await fireEvent(list, "endReached");
  const retry = await screen.findByRole("button", { name: "Réessayer" });
  expect(title).toBeVisible();
  expect(screen.getByLabelText("Actualiser les données")).toBeDisabled();
  await fireEvent(list, "endReached");
  expect(historyRead).toHaveBeenCalledTimes(2);

  // When
  await userEvent.press(retry);

  // Then the original results remain alongside the older page.
  expect(
    await screen.findByRole("header", { name: older.label }),
  ).toBeVisible();
  expect(
    await screen.findByRole("image", { name: "Image indisponible" }),
  ).toBeVisible();
  expect(screen.getByText(/au 2 juin 2026 à 00:00/)).toBeOnTheScreen();
  expect(screen.getByRole("header", { name: ended.label })).toBeVisible();
  expect(screen.getAllByRole("header", { name: "Résultats" })).toHaveLength(2);
  expect(screen.getByLabelText("Clics sur le lien, 2")).toBeOnTheScreen();
  expect(screen.getByLabelText("Clics sur le lien, 0")).toBeOnTheScreen();
  expect(list).toBeOnTheScreen();
  expect(historyRead.mock.calls).toEqual([[null], ["older"], ["older"]]);
});
