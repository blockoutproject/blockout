import { QueryClientProvider } from "@tanstack/react-query";
import {
  cleanup,
  fireEvent,
  render,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import { Alert } from "react-native";
import { createQueryClient } from "@/shared/query/query-client";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AnnouncementEditorScreen } from "../screens/editor-screen";

jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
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
const mockOverview = {
  today: "2026-06-10",
  active: {
    id: "current",
    startsAt: "2026-06-09T22:00:00Z",
    endsAt: "2026-06-10T22:00:00Z",
    message: { wordingMode: "shared", title: "En cours", images: [] },
  },
  scheduled: [
    {
      label: "Stage",
      startsAt: "2026-06-12T22:00:00Z",
      endsAt: "2026-06-13T22:00:00Z",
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
      save: useMutation({ mutationFn: mockSave }),
      publish: useMutation({ mutationFn: mockPublish }),
      discard: useMutation({ mutationFn: jest.fn() }),
    }),
  };
});
jest.mock("expo-router", () => ({
  ...jest.requireActual("expo-router"),
  useRouter: () => ({ dismissTo: mockDone }),
  useNavigation: () => ({ isFocused: () => true }),
  usePreventRemove: () => jest.fn(),
}));
jest.mock("react-native-keyboard-controller", () =>
  jest.requireActual("react-native-keyboard-controller/jest"),
);

const client = createQueryClient();
client.setDefaultOptions({ mutations: { gcTime: Infinity } });

function Editor() {
  return (
    <QueryClientProvider client={client}>
      <ThemeProvider>
        <ActionFeedbackProvider scopeKey="editor">
          <AnnouncementEditorScreen />
        </ActionFeedbackProvider>
      </ThemeProvider>
    </QueryClientProvider>
  );
}

afterEach(async () => {
  mockScheduleRead.isError = false;
  mockDraftRead.isError = false;
  await cleanup();
  client.clear();
  jest.restoreAllMocks();
  jest.clearAllMocks();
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
