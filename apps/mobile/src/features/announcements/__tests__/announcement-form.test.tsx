import { QueryClientProvider } from "@tanstack/react-query";
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import { Alert } from "react-native";
import type {
  AnnouncementDraftResponse,
  AnnouncementOverviewResponse,
  EditableAnnouncementResponse,
} from "../../../../.generated/schemas/index.zod";
import { ApiError } from "@/shared/api/api-fetch";
import { nativeAlertAction } from "@/shared/native/test-support/native-alert";
import "@/shared/native/test-support/tab-view-native";
import { createQueryClient } from "@/shared/query/query-client";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AnnouncementEditorScreen } from "../screens/editor-screen";
import { AnnouncementOverviewScreen } from "../screens/overview-screen";

jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
let mockFocused = true;
const mockChange = jest.fn();
const mockRemove = jest.fn();
const mockPush = jest.fn();
const mockPublish = jest.fn();
const mockSave = jest.fn();
const mockDone = jest.fn();
const mockScheduleRead = {
  isError: false,
  refetch: jest.fn(async () => undefined),
};
const stageImageId = "00000000-0000-4000-8000-000000000004";
const workshopImageId = "00000000-0000-4000-8000-000000000005";
const mockScheduled = {
  id: "00000000-0000-4000-8000-000000000002",
  label: "Stage",
  startsAt: "2026-06-12T22:00:00Z",
  endsAt: "2026-06-13T22:00:00Z",
};
const mockOverview = {
  today: "2026-06-10",
  hasDraft: true,
  active: {
    id: "00000000-0000-4000-8000-000000000001",
    totals: { automaticDisplays: 8, voluntaryOpenings: 0, linkClicks: 2 },
    startsAt: "2026-06-08T22:00:00Z",
    endsAt: "2026-06-10T22:00:00Z",
    message: { wordingMode: "shared", title: "En cours", images: [] },
  },
  scheduled: [
    mockScheduled,
    {
      id: "00000000-0000-4000-8000-000000000003",
      label: "Finale",
      startsAt: "2026-06-13T22:00:00Z",
      endsAt: "2026-06-14T22:00:00Z",
    },
  ],
} satisfies AnnouncementOverviewResponse;
const mockDraft: AnnouncementDraftResponse = {
  startDate: mockOverview.today,
  endDate: "2026-06-13",
  message: { wordingMode: "shared", title: "Nouvelle", images: [] },
};
const mockDraftRead = {
  data: { draft: mockDraft },
  isError: false,
  refetch: jest.fn(async () => undefined),
};
const mockPublications: EditableAnnouncementResponse[] = [
  { ...mockOverview.active, stage: "active" },
  {
    ...mockScheduled,
    stage: "scheduled",
    message: {
      wordingMode: "per-image",
      url: "https://club.example/stage",
      actionLabel: "Découvrir",
      images: [
        { id: stageImageId, title: mockScheduled.label },
        { id: workshopImageId, title: "Ateliers" },
      ].map(({ id, title }) => ({
        id,
        title,
        url: `/administration/announcements/images/${id}`,
        width: 400,
        height: 500,
      })),
    },
  },
];

jest.mock("../api/reader", () => ({}));
jest.mock("../api/administration", () => {
  const { useMutation } = jest.requireActual("@tanstack/react-query");
  return {
    useAnnouncementOverview: () => ({
      data: mockOverview,
      ...mockScheduleRead,
    }),
    useEditableAnnouncement: (id?: string) => ({
      data: mockPublications.find((item) => item.id === id),
    }),
    useOperatorImage: () => undefined,
    useRemoveAnnouncement: () => useMutation({ mutationFn: mockRemove }),
    useAnnouncementDraft: () => mockDraftRead,
    useAnnouncementActions: () => ({
      change: useMutation({ mutationFn: mockChange }),
      save: useMutation({ mutationFn: mockSave }),
      publish: useMutation({ mutationFn: mockPublish }),
      discard: useMutation({ mutationFn: jest.fn() }),
    }),
  };
});
jest.mock("expo-router", () => ({
  ...jest.requireActual("expo-router"),
  useRouter: () => ({ dismissTo: mockDone, push: mockPush }),
  useIsFocused: () => mockFocused,
  useNavigation: () => ({ isFocused: () => mockFocused }),
  usePreventRemove: () => jest.fn(),
}));
jest.mock("react-native-keyboard-controller", () =>
  jest.requireActual("react-native-keyboard-controller/jest"),
);

const client = createQueryClient();
client.setDefaultOptions({ mutations: { gcTime: Infinity } });

function Editor({ id, overview }: { id?: string; overview?: boolean }) {
  return (
    <QueryClientProvider client={client}>
      <ThemeProvider>
        <ActionFeedbackProvider scopeKey="editor">
          {overview ? (
            <AnnouncementOverviewScreen />
          ) : (
            <AnnouncementEditorScreen id={id} />
          )}
        </ActionFeedbackProvider>
      </ThemeProvider>
    </QueryClientProvider>
  );
}

afterEach(async () => {
  mockFocused = true;
  mockScheduleRead.isError = false;
  mockDraftRead.isError = false;
  mockDraftRead.data = { draft: mockDraft };
  await cleanup();
  client.clear();
  jest.restoreAllMocks();
  jest.clearAllMocks();
  mockChange.mockReset();
  mockRemove.mockReset();
});

it("returns from the preview to the same unsaved correction", async () => {
  // Given the operator is editing a live title without a link.
  const user = userEvent.setup();
  await render(<Editor id={mockOverview.active.id} />);
  const title = screen.getByLabelText("Titre");
  expect(title).toHaveDisplayValue("En cours");

  // When
  await user.clear(title);
  await user.type(title, "Modifié");
  await user.press(screen.getByRole("button", { name: "Aperçu" }));

  // Then
  expect(screen.getByRole("header", { name: "Modifié" })).toBeVisible();
  expect(screen.getByRole("button", { name: "Compris" })).toBeDisabled();
  await user.press(screen.getByRole("button", { name: "Retour à l’éditeur" }));
  expect(screen.queryByRole("header", { name: "Modifié" })).toBeNull();
  expect(screen.getByLabelText("Titre")).toHaveDisplayValue("Modifié");

  await user.paste(
    screen.getByLabelText("Adresse du lien (facultatif)"),
    "https://club.example/actualites",
  );
  await user.press(screen.getByRole("button", { name: "Aperçu" }));
  expect(screen.getByRole("header", { name: "Modifié" })).toBeVisible();
  expect(screen.getByRole("button", { name: "En savoir plus" })).toBeDisabled();
  expect(mockChange).not.toHaveBeenCalled();
});

it("checks scheduled overlaps first and sends only the live identity confirmed in the native dialog", async () => {
  // Given the draft ends on the first day of Stage.
  const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await render(<Editor />);
  expect(
    screen.getByRole("button", { name: "Enregistrer le brouillon" }),
  ).toBeDisabled();
  const publish = screen.getByRole("button", { name: "Publier maintenant" });
  await user.press(publish);
  expect(
    await screen.findByRole("alert", { name: /chevauchent.*Stage/ }),
  ).toBeVisible();
  expect(alert).not.toHaveBeenCalled();

  // When the operator shortens the period and cancels the first confirmation.
  const end = screen.getByLabelText("Fin incluse");
  await user.clear(end);
  await user.type(end, "12062026");
  expect(end).toHaveDisplayValue("12/06/2026");
  expect(screen.queryByRole("alert")).toBeNull();
  await user.press(publish);
  await user.press(publish);
  expect(alert).toHaveBeenCalledTimes(1);
  expect(alert.mock.lastCall?.[1]).toMatch(/En cours.*Nouvelle/);
  await act(nativeAlertAction("Annuler"));
  expect(mockPublish).not.toHaveBeenCalled();

  // Then only a new, confirmed press publishes the replacement.
  await user.press(publish);
  expect(alert).toHaveBeenCalledTimes(2);
  expect(mockPublish).not.toHaveBeenCalled();
  await act(nativeAlertAction("Remplacer et publier"));
  await waitFor(() =>
    expect(mockDone).toHaveBeenCalledWith("/administration/announcements"),
  );
  expect(mockPublish).toHaveBeenCalledTimes(1);
  expect(mockPublish.mock.calls[0][0].metadata).toMatchObject({
    expectedActiveId: mockOverview.active.id,
    endDate: "2026-06-12",
    message: { title: "Nouvelle" },
  });
});

it("preserves an explicit label equal to the link default until the operator clears it", async () => {
  // Given
  const user = userEvent.setup();
  await render(<Editor />);
  const label = screen.getByLabelText("Texte du bouton");
  const url = screen.getByLabelText("Adresse du lien (facultatif)");
  expect(screen.getByPlaceholderText("Compris")).toBe(label);
  await user.paste(url, "https://club.example/");
  expect(screen.getByPlaceholderText("En savoir plus")).toBe(label);
  expect(label).toHaveDisplayValue("");

  // When
  await user.type(label, "En savoir plus");
  await user.clear(url);
  expect(url).toHaveDisplayValue("");
  expect(label).toHaveDisplayValue("En savoir plus");
  await user.press(screen.getByRole("button", { name: "Aperçu" }));

  // Then
  expect(screen.getByRole("button", { name: "En savoir plus" })).toBeDisabled();
  await user.press(screen.getByRole("button", { name: "Retour à l’éditeur" }));
  await user.clear(label);
  await user.press(screen.getByRole("button", { name: "Aperçu" }));
  expect(screen.getByRole("button", { name: "Compris" })).toBeDisabled();
});

it("keeps an incomplete draft on write failure and refresh only reads until explicit resubmission", async () => {
  // Given
  mockSave.mockRejectedValueOnce(new Error("network"));
  const user = userEvent.setup();
  await render(<Editor />);
  await user.clear(screen.getByLabelText("Titre"));
  const url = screen.getByLabelText("Adresse du lien (facultatif)");
  await user.type(url, "https://");
  const save = screen.getByRole("button", { name: "Enregistrer le brouillon" });

  // When
  await user.press(save);
  expect(
    await screen.findByRole("alert", { name: /Une erreur est survenue/ }),
  ).toBeVisible();
  expect(save).toBeEnabled();
  expect(mockSave.mock.calls[0][0].metadata.message).toMatchObject({
    title: "",
    url: "https://",
  });
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  expect(mockScheduleRead.refetch).toHaveBeenCalledTimes(1);
  expect(mockDraftRead.refetch).toHaveBeenCalledTimes(1);
  mockDraftRead.data = {
    draft: {
      ...mockDraft,
      message: { ...mockDraft.message, title: "Autre brouillon" },
    },
  };
  await screen.rerender(<Editor />);

  // Then a newer shared draft leaves the local edits intact without replaying the write.
  expect(mockSave).toHaveBeenCalledTimes(1);
  expect(mockDone).not.toHaveBeenCalled();
  expect(screen.getByLabelText("Titre")).toHaveDisplayValue("");
  expect(url).toHaveDisplayValue("https://");
  await user.type(url, "club.example");
  await user.press(save);
  await waitFor(() => expect(mockDone).toHaveBeenCalledTimes(1));
  expect(mockSave).toHaveBeenCalledTimes(2);
  expect(mockSave.mock.calls[1][0].metadata.message).toMatchObject({
    title: "",
    url: "https://club.example",
  });
});

it("retries the displayed failed read and restores the same edited input", async () => {
  // Given
  const user = userEvent.setup();
  await render(<Editor />);
  await user.type(screen.getByLabelText("Sous-texte (facultatif)"), "Modifié");
  mockScheduleRead.isError = true;
  mockDraftRead.isError = true;
  await screen.rerender(<Editor />);
  expect(screen.queryByLabelText("Sous-texte (facultatif)")).toBeNull();
  expect(
    screen.queryByRole("button", { name: "Enregistrer le brouillon" }),
  ).toBeNull();

  // When the schedule recovers before the draft.
  await user.press(screen.getByRole("button", { name: "Réessayer" }));
  expect(mockScheduleRead.refetch).toHaveBeenCalledTimes(1);
  expect(mockDraftRead.refetch).not.toHaveBeenCalled();
  mockScheduleRead.isError = false;
  await screen.rerender(<Editor />);
  await user.press(screen.getByRole("button", { name: "Réessayer" }));
  expect(mockDraftRead.refetch).toHaveBeenCalledTimes(1);
  mockDraftRead.isError = false;
  await screen.rerender(<Editor />);

  // Then
  expect(screen.getByLabelText("Sous-texte (facultatif)")).toHaveDisplayValue(
    "Modifié",
  );
  expect(mockSave).not.toHaveBeenCalled();
  expect(mockPublish).not.toHaveBeenCalled();
});

it("keeps the original live start and a failed correction separate from the shared draft", async () => {
  // Given
  const user = userEvent.setup();
  const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
  mockChange.mockRejectedValueOnce(new Error("Lost response"));
  await render(<Editor id={mockOverview.active.id} />);
  expect(screen.getByText(/09\/06\/2026/)).toBeOnTheScreen();
  expect(screen.queryByLabelText("Début")).toBeNull();
  expect(screen.queryByRole("button", { name: /le brouillon/ })).toBeNull();
  const save = screen.getByRole("button", {
    name: "Enregistrer les modifications",
  });
  expect(save).toBeDisabled();
  const end = screen.getByLabelText("Fin incluse");
  await user.clear(end);
  await user.type(end, "09062026");
  await user.press(save);
  expect(
    await screen.findByRole("alert", { name: /La fin doit être aujourd’hui/ }),
  ).toBeVisible();
  expect(mockChange).not.toHaveBeenCalled();
  await user.paste(end, "13062026");
  await user.press(save);
  expect(
    await screen.findByRole("alert", { name: /chevauchent.*Stage/ }),
  ).toBeVisible();
  expect(mockChange).not.toHaveBeenCalled();

  // When a valid correction loses its response.
  await user.paste(end, "12062026");
  await user.type(screen.getByLabelText("Texte du bouton"), "S’inscrire");
  const url = "https://club.example/inscription";
  const link = screen.getByLabelText("Adresse du lien (facultatif)");
  await user.paste(link, url);
  await user.press(save);
  expect(
    await screen.findByRole("alert", { name: /Une erreur est survenue/ }),
  ).toBeVisible();
  expect(mockChange).toHaveBeenCalledTimes(1);
  expect(mockDone).not.toHaveBeenCalled();

  // Then a manual retry can include another edit to that same publication.
  expect(link).toHaveDisplayValue(url);
  await user.type(link, "s");
  await user.press(save);
  await waitFor(() => expect(mockDone).toHaveBeenCalledTimes(1));
  expect(mockChange).toHaveBeenCalledTimes(2);
  expect(mockChange.mock.calls[1][0]).toMatchObject({
    id: mockOverview.active.id,
    data: {
      metadata: {
        expectedStage: "active",
        endDate: "2026-06-12",
        message: {
          url: url + "s",
          title: "En cours",
          actionLabel: "S’inscrire",
        },
      },
    },
  });
  const { metadata } = mockChange.mock.calls[1][0].data;
  expect(metadata.startDate).toBeUndefined();
  expect(metadata.expectedActiveId).toBeUndefined();
  expect(mockSave).not.toHaveBeenCalled();
  expect(alert).not.toHaveBeenCalled();
});

it("requires every scheduled image title and preserves the custom button without a link", async () => {
  // Given
  const user = userEvent.setup();
  await render(<Editor id={mockScheduled.id} />);
  const title = screen.getByDisplayValue("Ateliers");
  await user.clear(title);
  await user.type(title, "   ");
  await user.clear(screen.getByLabelText("Adresse du lien (facultatif)"));
  const save = screen.getByRole("button", {
    name: "Enregistrer les modifications",
  });

  // When
  await user.press(save);
  expect(
    await screen.findByRole("alert", {
      name: "Ajoutez le titre de cette image.",
    }),
  ).toBeVisible();
  expect(mockChange).not.toHaveBeenCalled();

  // Then the operator can correct the second title and keep the custom label.
  await user.paste(title, "Finale");
  expect(screen.getByLabelText("Texte du bouton")).toHaveDisplayValue(
    "Découvrir",
  );
  await user.press(save);
  await waitFor(() => expect(mockDone).toHaveBeenCalledTimes(1));
  expect(mockChange).toHaveBeenCalledTimes(1);
  const { message } = mockChange.mock.calls[0][0].data.metadata;
  expect(message).toMatchObject({
    wordingMode: "per-image",
    actionLabel: "Découvrir",
    images: [
      { retainedImageId: stageImageId, title: "Stage" },
      { retainedImageId: workshopImageId, title: "Finale" },
    ],
  });
  expect(message.url).toBeFalsy();
  expect(mockSave).not.toHaveBeenCalled();
});

it("excludes the edited schedule and checks other periods before confirming an immediate replacement", async () => {
  // Given the new period covers both the edited announcement and Finale.
  const user = userEvent.setup();
  const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
  await render(<Editor id={mockScheduled.id} />);
  const start = screen.getByLabelText("Début");
  const end = screen.getByLabelText("Fin incluse");
  await user.clear(start);
  await user.type(start, "10062026");
  await user.paste(end, "14062026");
  const publish = screen.getByRole("button", { name: "Publier maintenant" });
  await user.press(publish);
  expect(
    await screen.findByRole("alert", { name: /chevauchent.*Finale/ }),
  ).toBeVisible();
  expect(alert).not.toHaveBeenCalled();

  // When the operator restores the original end and declines replacement.
  await user.paste(end, "13062026");
  await user.press(publish);
  expect(alert.mock.lastCall?.[1]).toMatch(/En cours.*Stage/);
  await act(nativeAlertAction("Annuler"));
  expect(mockChange).not.toHaveBeenCalled();

  // Then confirming changes the schedule instead of publishing the draft.
  await user.press(publish);
  expect(alert).toHaveBeenCalledTimes(2);
  expect(mockChange).not.toHaveBeenCalled();
  await act(nativeAlertAction("Remplacer et publier"));
  await waitFor(() => expect(mockDone).toHaveBeenCalledTimes(1));
  expect(mockPublish).not.toHaveBeenCalled();
  expect(mockChange).toHaveBeenCalledTimes(1);
  expect(mockChange.mock.calls[0][0]).toMatchObject({
    id: mockScheduled.id,
    data: {
      metadata: {
        expectedStage: "scheduled",
        expectedActiveId: mockOverview.active.id,
        startDate: "2026-06-10",
        endDate: "2026-06-13",
        message: { wordingMode: "per-image", actionLabel: "Découvrir" },
      },
    },
  });
});

it("shows only live totals including past clicks and opens the history", async () => {
  // Given
  await render(<Editor overview />);
  expect(screen.getByRole("header", { name: "Résultats" })).toBeVisible();
  expect(screen.getByLabelText("Affichages automatiques, 8")).toBeOnTheScreen();
  expect(screen.getByLabelText("Ouvertures volontaires, 0")).toBeOnTheScreen();
  expect(screen.getByLabelText("Clics sur le lien, 2")).toBeOnTheScreen();

  // When
  await userEvent.press(screen.getByRole("button", { name: "Historique" }));

  // Then
  expect(mockPush).toHaveBeenCalledWith(
    "/administration/announcements/history",
  );
});

it.each([
  {
    label: "En cours",
    id: mockOverview.active.id,
    stage: "active",
    action: "Retirer maintenant",
    cancel: "Annuler",
    success: "Annonce retirée.",
  },
  {
    label: "Stage",
    id: mockScheduled.id,
    stage: "scheduled",
    action: "Annuler la programmation",
    cancel: "Conserver",
    success: "Programmation annulée.",
  },
])(
  "confirms removal of $label from its private preview",
  async ({ label, id, stage, action, cancel, success }) => {
    // Given
    const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
    const user = userEvent.setup();
    await render(<Editor overview />);
    const removal = Promise.withResolvers<void>();
    mockRemove.mockReturnValueOnce(removal.promise);
    const row = screen.getByRole("button", { name: new RegExp(label) });
    await user.press(row);
    await user.press(screen.getByRole("button", { name: "Modifier" }));
    expect(mockPush).toHaveBeenCalledWith({
      pathname: "/administration/announcements/editor",
      params: { id },
    });
    expect(screen.queryByRole("button", { name: action })).toBeNull();

    // When the operator backs out, then explicitly confirms removal.
    await user.press(row);
    await user.press(screen.getByRole("button", { name: action }));
    expect(alert.mock.lastCall?.[1]).toContain(label);
    await act(nativeAlertAction(cancel));
    expect(mockRemove).not.toHaveBeenCalled();
    await user.press(screen.getByRole("button", { name: action }));
    expect(alert).toHaveBeenCalledTimes(2);
    expect(mockRemove).not.toHaveBeenCalled();
    await act(nativeAlertAction(action));

    // Then the preview stays locked until the removal succeeds.
    await waitFor(() => expect(mockRemove).toHaveBeenCalledTimes(1));
    expect(mockRemove.mock.calls[0][0]).toEqual({ id, stage });
    expect(
      await screen.findByRole("button", { name: action, busy: true }),
    ).toBeDisabled();
    expect(screen.getByRole("button", { name: "Modifier" })).toBeDisabled();
    await act(async () => removal.resolve());
    expect(await screen.findByRole("alert", { name: success })).toBeVisible();
    expect(screen.queryByRole("button", { name: action })).toBeNull();
    expect(
      screen.getByRole("button", { name: "Reprendre le brouillon" }),
    ).toBeEnabled();
  },
);

it.each([true, false])(
  "reports a stale cancellation only on the visible overview (focused %s) without retrying",
  async (focused) => {
    // Given
    jest.spyOn(Alert, "alert").mockImplementation(() => {});
    const removal = Promise.withResolvers<void>();
    mockRemove.mockReturnValueOnce(removal.promise);
    const user = userEvent.setup();
    await render(<Editor overview />);
    const row = screen.getByRole("button", { name: /Stage/ });
    await user.press(row);
    await user.press(
      screen.getByRole("button", { name: "Annuler la programmation" }),
    );
    await act(nativeAlertAction("Annuler la programmation"));
    await waitFor(() => expect(row).toBeDisabled());

    // When
    mockFocused = focused;
    await act(async () => removal.reject(new ApiError("http", 409)));

    // Then
    await waitFor(() => expect(row).toBeEnabled());
    expect(
      !!screen.queryByRole("alert", { name: /La diffusion a changé/ }),
    ).toBe(focused);
    expect(mockRemove).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole("button", { name: "Modifier" })).toBeNull();
  },
);
