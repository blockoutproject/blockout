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
import { ApiError } from "@/shared/api/api-fetch";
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
const mockDraftRead = {
  isError: false,
  refetch: jest.fn(async () => undefined),
};
const mockScheduled = {
  id: "next",
  label: "Stage",
  startsAt: "2026-06-12T22:00:00Z",
  endsAt: "2026-06-13T22:00:00Z",
};
const mockOverview = {
  today: "2026-06-10",
  hasDraft: true,
  active: {
    id: "current",
    totals: { automaticDisplays: 8, voluntaryOpenings: 0, linkClicks: 2 },
    startsAt: "2026-06-08T22:00:00Z",
    endsAt: "2026-06-10T22:00:00Z",
    message: { wordingMode: "shared", title: "En cours", images: [] },
  },
  scheduled: [
    mockScheduled,
    {
      id: "later",
      label: "Finale",
      startsAt: "2026-06-13T22:00:00Z",
      endsAt: "2026-06-14T22:00:00Z",
    },
  ],
};

jest.mock("../api/reader", () => ({}));
jest.mock("../api/administration", () => {
  const { useMutation } = jest.requireActual("@tanstack/react-query");
  return {
    useAnnouncementOverview: () => ({
      data: mockOverview,
      ...mockScheduleRead,
    }),
    useEditableAnnouncement: (id?: string) => ({
      data:
        id === "current"
          ? { ...mockOverview.active, stage: "active" }
          : id === "next"
            ? {
                ...mockScheduled,
                stage: "scheduled",
                message: {
                  wordingMode: "per-image",
                  url: "https://club.example/stage",
                  actionLabel: "Découvrir",
                  images: ["Stage", "Ateliers"].map((title, index) => ({
                    id: "image-" + index,
                    url: "/images/" + index,
                    width: 400,
                    height: 500,
                    title,
                  })),
                },
              }
            : undefined,
    }),
    useOperatorImage: () => undefined,
    useRemoveAnnouncement: () => useMutation({ mutationFn: mockRemove }),
    useAnnouncementDraft: () => ({
      data: {
        draft: {
          startDate: "2026-06-10",
          endDate: "2026-06-13",
          message: { wordingMode: "shared", title: "Nouvelle", images: [] },
        },
      },
      ...mockDraftRead,
    }),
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
  await cleanup();
  client.clear();
  jest.restoreAllMocks();
  jest.clearAllMocks();
  mockChange.mockReset();
  mockRemove.mockReset();
});

it("returns from the preview to the same unsaved correction", async () => {
  const user = userEvent.setup();
  await render(<Editor id="current" />);
  await fireEvent.changeText(screen.getByDisplayValue("En cours"), "Modifié");
  await user.press(screen.getByLabelText("Aperçu"));
  expect(screen.getByText("Modifié")).toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "Compris" })).toBeDisabled();
  await user.press(screen.getByRole("button", { name: "Retour à l’éditeur" }));
  expect(screen.queryByTestId("announcement-modal")).toBeNull();
  expect(screen.getByDisplayValue("Modifié")).toBeOnTheScreen();
  await fireEvent.changeText(
    screen.getByLabelText("Adresse du lien (facultatif)"),
    "https://club.example/actualites",
  );
  await user.press(screen.getByLabelText("Aperçu"));
  expect(screen.getByRole("button", { name: "En savoir plus" })).toBeDisabled();
  expect(mockChange).not.toHaveBeenCalled();
});

it("checks scheduled overlaps first and sends only the live identity confirmed in the native dialog", async () => {
  const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
  const user = userEvent.setup();
  await render(<Editor />);
  expect(screen.getByLabelText("Enregistrer le brouillon")).toBeDisabled();
  const publish = screen.getByLabelText("Publier maintenant");
  await user.press(publish);
  expect(await screen.findByText(/chevauchent.*Stage/)).toBeOnTheScreen();
  expect(alert).not.toHaveBeenCalled();
  await fireEvent.changeText(screen.getByLabelText("Fin incluse"), "12062026");
  await user.press(publish);
  await user.press(publish);
  expect(alert).toHaveBeenCalledTimes(1);
  alert.mock.calls[0][2]?.[0].onPress?.();
  expect(mockPublish).not.toHaveBeenCalled();
  await user.press(publish);
  alert.mock.calls[1][2]?.[1].onPress?.();
  await waitFor(() =>
    expect(mockDone).toHaveBeenCalledWith("/administration/announcements"),
  );
  expect(mockPublish).toHaveBeenCalledTimes(1);
  expect(mockPublish.mock.calls[0][0].metadata).toMatchObject({
    expectedActiveId: "current",
    endDate: "2026-06-12",
    message: { title: "Nouvelle" },
  });
});

it("changes the button hint with the link without overwriting an explicit label", async () => {
  await render(<Editor />);
  const label = screen.getByLabelText("Texte du bouton");
  const url = screen.getByLabelText("Adresse du lien (facultatif)");
  expect(label).toHaveProp("placeholder", "Compris");
  await fireEvent.changeText(url, "https://club.example/");
  expect(label).toHaveProp("placeholder", "En savoir plus");
  expect(label).toHaveDisplayValue("");
  await fireEvent.changeText(label, "Continuer");
  await fireEvent.changeText(url, "");
  expect(label).toHaveDisplayValue("Continuer");
  await fireEvent.press(screen.getByLabelText("Aperçu"));
  expect(screen.getByRole("button", { name: "Continuer" })).toBeDisabled();
});

it("keeps an incomplete draft on write failure and refresh only reads until explicit resubmission", async () => {
  mockSave.mockRejectedValueOnce(new Error("network"));
  const user = userEvent.setup();
  await render(<Editor />);
  await fireEvent.changeText(screen.getByLabelText("Titre"), "");
  await fireEvent.changeText(
    screen.getByLabelText("Adresse du lien (facultatif)"),
    "https://",
  );
  const save = screen.getByLabelText("Enregistrer le brouillon");
  await user.press(save);
  await waitFor(() => expect(save).toBeEnabled());
  expect(
    screen.getByLabelText("Adresse du lien (facultatif)"),
  ).toHaveDisplayValue("https://");
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");
  expect(mockScheduleRead.refetch).toHaveBeenCalledTimes(1);
  expect(mockDraftRead.refetch).toHaveBeenCalledTimes(1);
  expect(mockSave).toHaveBeenCalledTimes(1);
  expect(mockDone).not.toHaveBeenCalled();
  await user.press(save);
  await waitFor(() => expect(mockDone).toHaveBeenCalledTimes(1));
  expect(mockSave.mock.calls[1][0].metadata.message).toMatchObject({
    title: "",
    url: "https://",
  });
});

it("retries the displayed failed read and restores the same edited input", async () => {
  const user = userEvent.setup();
  await render(<Editor />);
  await fireEvent.changeText(
    screen.getByLabelText("Sous-texte (facultatif)"),
    "Modifié",
  );
  mockScheduleRead.isError = true;
  mockDraftRead.isError = true;
  await screen.rerender(<Editor />);
  expect(screen.queryByLabelText("Sous-texte (facultatif)")).toBeNull();
  expect(screen.queryByLabelText("Enregistrer le brouillon")).toBeNull();
  await user.press(screen.getByLabelText("Réessayer"));
  expect(mockScheduleRead.refetch).toHaveBeenCalledTimes(1);
  expect(mockDraftRead.refetch).not.toHaveBeenCalled();
  mockScheduleRead.isError = false;
  await screen.rerender(<Editor />);
  await user.press(screen.getByLabelText("Réessayer"));
  expect(mockDraftRead.refetch).toHaveBeenCalledTimes(1);
  mockDraftRead.isError = false;
  await screen.rerender(<Editor />);
  expect(screen.getByLabelText("Sous-texte (facultatif)")).toHaveDisplayValue(
    "Modifié",
  );
  expect(mockSave).not.toHaveBeenCalled();
  expect(mockPublish).not.toHaveBeenCalled();
});

it("keeps the original live start and a failed correction separate from the shared draft", async () => {
  const user = userEvent.setup();
  const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
  mockChange.mockRejectedValueOnce(new Error("Lost response"));
  await render(<Editor id="current" />);
  expect(screen.getByText(/09\/06\/2026/)).toBeOnTheScreen();
  expect(screen.queryByLabelText("Début")).toBeNull();
  expect(screen.queryByLabelText("Enregistrer le brouillon")).toBeNull();
  expect(screen.queryByLabelText("Supprimer le brouillon")).toBeNull();
  const save = screen.getByLabelText("Enregistrer les modifications");
  expect(save).toBeDisabled();
  const end = screen.getByLabelText("Fin incluse");
  await fireEvent.changeText(end, "09062026");
  await user.press(save);
  expect(mockChange).not.toHaveBeenCalled();
  await fireEvent.changeText(end, "13062026");
  await user.press(save);
  expect(await screen.findByText(/chevauchent.*Stage/)).toBeOnTheScreen();
  await fireEvent.changeText(end, "12062026");
  await fireEvent.changeText(
    screen.getByLabelText("Texte du bouton"),
    "S’inscrire",
  );
  const url = "https://club.example/inscription";
  await fireEvent.changeText(
    screen.getByLabelText("Adresse du lien (facultatif)"),
    url,
  );
  await user.press(save);
  await waitFor(() => expect(mockChange).toHaveBeenCalledTimes(1));
  expect(mockDone).not.toHaveBeenCalled();
  expect(
    screen.getByLabelText("Adresse du lien (facultatif)"),
  ).toHaveDisplayValue(url);
  await user.press(save);
  await waitFor(() => expect(mockDone).toHaveBeenCalledTimes(1));
  expect(mockChange).toHaveBeenCalledTimes(2);
  expect(mockChange.mock.calls[1][0]).toMatchObject({
    id: "current",
    data: {
      metadata: {
        expectedStage: "active",
        endDate: "2026-06-12",
        message: { url, title: "En cours", actionLabel: "S’inscrire" },
      },
    },
  });
  const { metadata } = mockChange.mock.calls[1][0].data;
  expect(metadata.startDate).toBeUndefined();
  expect(metadata.expectedActiveId).toBeUndefined();
  expect(alert).not.toHaveBeenCalled();
});

it("requires every scheduled image title and preserves the custom button without a link", async () => {
  const user = userEvent.setup();
  await render(<Editor id="next" />);
  const title = screen.getByDisplayValue("Ateliers");
  await fireEvent.changeText(title, "   ");
  await fireEvent.changeText(
    screen.getByLabelText("Adresse du lien (facultatif)"),
    "",
  );
  const save = screen.getByLabelText("Enregistrer les modifications");
  await user.press(save);
  expect(mockChange).not.toHaveBeenCalled();

  await fireEvent.changeText(title, "Finale");
  expect(screen.getByDisplayValue("Découvrir")).toBeOnTheScreen();
  await user.press(screen.getByLabelText("Aperçu"));
  expect(screen.getByRole("button", { name: "Découvrir" })).toBeDisabled();
  await user.press(screen.getByRole("button", { name: "Retour à l’éditeur" }));
  await user.press(save);
  await waitFor(() => expect(mockDone).toHaveBeenCalledTimes(1));
  const { message } = mockChange.mock.calls[0][0].data.metadata;
  expect(message).toMatchObject({
    wordingMode: "per-image",
    actionLabel: "Découvrir",
    images: [
      { retainedImageId: "image-0", title: "Stage" },
      { retainedImageId: "image-1", title: "Finale" },
    ],
  });
  expect(message.url).toBeFalsy();
  expect(mockSave).not.toHaveBeenCalled();
});

it("excludes the edited schedule and checks other periods before confirming an immediate replacement", async () => {
  const user = userEvent.setup();
  const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
  await render(<Editor id="next" />);
  await fireEvent.changeText(screen.getByLabelText("Début"), "10062026");
  await fireEvent.changeText(screen.getByLabelText("Fin incluse"), "14062026");
  const publish = screen.getByLabelText("Publier maintenant");
  await user.press(publish);
  expect(await screen.findByText(/chevauchent.*Finale/)).toBeOnTheScreen();
  expect(alert).not.toHaveBeenCalled();
  await fireEvent.changeText(screen.getByLabelText("Fin incluse"), "13062026");
  await user.press(publish);
  alert.mock.calls[0][2]?.[0].onPress?.();
  expect(mockChange).not.toHaveBeenCalled();
  await user.press(publish);
  alert.mock.calls[1][2]?.[1].onPress?.();
  await waitFor(() => expect(mockDone).toHaveBeenCalledTimes(1));
  expect(mockPublish).not.toHaveBeenCalled();
  expect(mockChange.mock.calls[0][0]).toMatchObject({
    id: "next",
    data: {
      metadata: {
        expectedStage: "scheduled",
        expectedActiveId: "current",
        startDate: "2026-06-10",
        endDate: "2026-06-13",
        message: { wordingMode: "per-image", actionLabel: "Découvrir" },
      },
    },
  });
});

it("shows results only for the live announcement and keeps clicks without a current link", async () => {
  await render(<Editor overview />);
  expect(screen.getByRole("header", { name: "Résultats" })).toBeOnTheScreen();
  expect(screen.getByLabelText("Affichages automatiques, 8")).toBeOnTheScreen();
  expect(screen.getByLabelText("Ouvertures volontaires, 0")).toBeOnTheScreen();
  expect(screen.getByLabelText("Clics sur le lien, 2")).toBeOnTheScreen();
  await fireEvent.press(screen.getByRole("button", { name: "Historique" }));
  expect(mockPush).toHaveBeenCalledWith(
    "/administration/announcements/history",
  );
});

it.each([
  ["En cours", "current", "active", "Retirer maintenant"],
  ["Stage", "next", "scheduled", "Annuler la programmation"],
])(
  "confirms removal of %s from its private preview",
  async (label, id, stage, action) => {
    const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
    const user = userEvent.setup();
    await render(<Editor overview />);
    const removal = Promise.withResolvers<void>();
    mockRemove.mockReturnValueOnce(removal.promise);
    const row = screen.getByRole("button", { name: new RegExp(label) });
    await user.press(row);
    await user.press(screen.getByLabelText("Modifier"));
    expect(mockPush).toHaveBeenCalledWith({
      pathname: "/administration/announcements/editor",
      params: { id },
    });
    await user.press(row);
    await user.press(screen.getByLabelText(action));
    expect(alert.mock.calls[0][1]).toContain(label);
    alert.mock.calls[0][2]?.[0].onPress?.();
    expect(mockRemove).not.toHaveBeenCalled();
    await user.press(screen.getByLabelText(action));
    alert.mock.calls[1][2]?.[1].onPress?.();
    await waitFor(() => expect(mockRemove).toHaveBeenCalledTimes(1));
    expect(mockRemove.mock.calls[0][0]).toEqual({ id, stage });
    await screen.findByRole("button", { name: action, busy: true });
    expect(screen.getByLabelText("Modifier")).toBeDisabled();
    await act(async () => removal.resolve());
    expect(
      await screen.findByLabelText("Reprendre le brouillon"),
    ).toBeOnTheScreen();
  },
);

it.each([true, false])(
  "reports a stale cancellation only on the visible overview (focused %s) without retrying",
  async (focused) => {
    const alert = jest.spyOn(Alert, "alert").mockImplementation(() => {});
    const removal = Promise.withResolvers<void>();
    mockRemove.mockReturnValueOnce(removal.promise);
    const user = userEvent.setup();
    await render(<Editor overview />);
    const row = screen.getByRole("button", { name: /Stage/ });
    await user.press(row);
    await user.press(screen.getByLabelText("Annuler la programmation"));
    alert.mock.calls[0][2]?.[1].onPress?.();
    await waitFor(() => expect(row).toBeDisabled());
    mockFocused = focused;
    await act(async () => removal.reject(new ApiError("http", 409)));
    await waitFor(() => expect(row).toBeEnabled());
    expect(!!screen.queryByText(/La diffusion a changé/)).toBe(focused);
    expect(mockRemove).toHaveBeenCalledTimes(1);
    expect(screen.queryByLabelText("Modifier")).toBeNull();
  },
);
