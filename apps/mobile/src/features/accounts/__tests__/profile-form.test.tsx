import { useLayoutEffect, type PropsWithChildren } from "react";
import {
  useQueryClient,
  QueryClientProvider,
  onlineManager,
} from "@tanstack/react-query";
import { accountResponse } from "../test-support/account-response";
import * as nativePreview from "@/shared/api/binary-image-preview";
import { TECHNICAL_ERROR } from "@/shared/components/error-copy";
import { AccountFeedbackProvider } from "../test-support/account-feedback-provider";
import { nativeImageChoiceAction } from "@/shared/native/test-support/native-image-choices";
import { applicationAccessResponse as mockApplicationAccessResponse } from "@/shared/api/test-support/application-access";
import {
  getGetAccountPhotoQueryKey,
  getGetMyAccountQueryKey,
} from "../../../../.generated/mobile";
import { ApplicationAccessProvider } from "@/features/access/queries/use-application-access";
import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  userEvent,
  waitFor,
} from "@testing-library/react-native";
import * as ImagePicker from "expo-image-picker";
import { File } from "expo-file-system";
import { createQueryClient } from "@/shared/query/query-client";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { initializeV2Installation } from "@/features/onboarding/initialize-v2-installation";
import { ActionSheetIOS, Pressable, Text } from "react-native";
import {
  AccountSessionProvider,
  useAccountSession,
} from "../session/account-session-provider";
import { ProfileEditScreen } from "../screens/profile-edit-screen";
import { useCurrentAccount } from "../api/use-current-account";
import { credentialsFor, mockAuth0 } from "../test-support/native-auth0";

// The installed library controls native keyboard I/O; form and session behavior remain real.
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

// Navigation is an external boundary here; the discard guard has real-router coverage in its owning suite.
jest.mock("expo-router", () => ({
  ...jest.requireActual("expo-router"),
  usePreventRemove: () => jest.fn(),
  useRoute: () => ({ key: "profile-edit" }),
  useIsFocused: () => true,
  useNavigation: () => ({ dispatch: mockNavigate }),
  usePathname: () => "/profile/edit",
  useRouter: () => mockRouter,
}));
jest.mock("expo/fetch", () => ({
  fetch: (url: RequestInfo | URL, request?: RequestInit) =>
    String(url).endsWith("/application-access")
      ? Promise.resolve(Response.json(mockApplicationAccessResponse()))
      : mockFetch(url, request),
}));
jest.mock("expo-image-picker", () => ({
  ...jest.requireActual("expo-image-picker"),
  launchImageLibraryAsync: jest.fn(),
}));

jest.mock("expo-file-system", () => ({
  File: jest.fn((uri: string) =>
    uri.startsWith("file:///cache/ImagePicker/") ? mockPickedFile : mockFile,
  ),
  Paths: {
    cache: { uri: "file:///cache/" },
    normalize: jest.requireActual("expo-file-system").Paths.normalize,
  },
}));
jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));

const mockPickedFile = {
  exists: true,
  size: 8,
  type: "image/png",
  copy: jest.fn(),
  delete: jest.fn(),
};
const png = new Uint8Array([137, 80, 78, 71, 13, 10, 26, 10]);
const mockFile = Object.assign(new Blob([png], { type: "image/png" }), {
  bytes: async () => png,
  uri: "file:///prepared.png",
  exists: true,
  delete: jest.fn(),
});
const mockNavigate = jest.fn();
const mockRouter = {
  push: jest.fn(),
  replace: jest.fn(),
  back: mockNavigate,
  canGoBack: () => true,
};
const mockFetch = jest.fn<
  Promise<Response>,
  [RequestInfo | URL, RequestInit?]
>();
let publicClient = createQueryClient();
let client = publicClient;
// Failure presentation is isolated here; native retry defaults have their own Query suite.
client.setQueryDefaults([], { retry: false });
const account = accountResponse({
  accountId: "00000000-0000-4000-8000-000000000173",
  username: "Original",
  email: "one@example.invalid",
});
const previousEnvironment = { ...process.env };

beforeEach(() => {
  jest.useFakeTimers();
  jest
    .spyOn(ActionSheetIOS, "showActionSheetWithOptions")
    .mockImplementation(() => {});
  jest.spyOn(ActionSheetIOS, "dismissActionSheet").mockImplementation(() => {});
  mockFile.exists = true;
  mockFile.delete.mockReset();
  mockPickedFile.delete.mockReset();
  mockPickedFile.copy.mockReset().mockResolvedValue(undefined);
  jest
    .mocked(File)
    .mockReset()
    .mockImplementation(
      (...parts) =>
        (parts.length === 1 ? mockPickedFile : mockFile) as unknown as File,
    );
  publicClient = createQueryClient();
  client = publicClient;
  // Failure presentation is isolated here; native retry defaults have their own Query suite.
  client.setQueryDefaults([], { retry: false });
  mockNavigate.mockReset();
  Object.assign(process.env, {
    EXPO_PUBLIC_API_URL: "https://api.example.invalid",
    EXPO_PUBLIC_AUTH0_DOMAIN: "identity.example.invalid",
    EXPO_PUBLIC_AUTH0_CLIENT_ID: "mobile-test",
  });
  jest.mocked(initializeV2Installation).mockReset().mockResolvedValue();
  mockAuth0.hasValidCredentials.mockReset().mockResolvedValue(true);
  mockAuth0.getCredentials
    .mockReset()
    .mockResolvedValue(credentialsFor("auth0|one"));
  mockAuth0.clearCredentials.mockReset().mockResolvedValue();
  jest
    .mocked(ImagePicker.launchImageLibraryAsync)
    .mockReset()
    .mockResolvedValue({ canceled: true, assets: null });
  mockAuth0.saveCredentials.mockReset().mockResolvedValue();
  mockAuth0.webAuth.mockReset().mockResolvedValue(credentialsFor("auth0|one"));
  mockFetch.mockReset().mockImplementation(async () => json(account));
});
afterEach(async () => {
  await cleanup();
  client.clear();
  publicClient.clear();
  // Jest owns pending native/Query batching; restore real time only after unmounted work is drained.
  await act(async () => jest.runOnlyPendingTimersAsync());
  jest.useRealTimers();
  process.env = { ...previousEnvironment };
  jest.restoreAllMocks();
});

/** Real account/form owners with controlled I/O; navigation intent is observed without unmounting the editor. */
async function mountProfile() {
  await render(
    <QueryClientProvider client={publicClient}>
      <ThemeProvider>
        <ApplicationAccessProvider>
          <AccountSessionProvider>
            <PrivateQueries>
              <AccountFeedbackProvider>
                <ProfileEditScreen admitted />
                <SessionActions />
              </AccountFeedbackProvider>
            </PrivateQueries>
          </AccountSessionProvider>
        </ApplicationAccessProvider>
      </ThemeProvider>
    </QueryClientProvider>,
  );
}

/** Exercises actual lifecycle commands around delayed preparation/saves without a production bypass. */
function SessionActions() {
  const session = useAccountSession();
  const account = useCurrentAccount();
  return (
    <>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel="Relire le compte"
        onPress={() => void account.refetch()}
      >
        <Text>Relire le compte</Text>
      </Pressable>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel="Quitter la session"
        onPress={() => void session.clearCredentials()}
      >
        <Text>Quitter</Text>
      </Pressable>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel="Revenir au compte"
        onPress={() => void session.signIn("mobile-test")}
      >
        <Text>Revenir</Text>
      </Pressable>
    </>
  );
}

/** Synthetic JSON response at the actual Fetch boundary. */
function json(value: unknown, status = 200) {
  return new Response(JSON.stringify(value), {
    status,
    headers: {
      "Content-Type":
        status >= 400 ? "application/problem+json" : "application/json",
    },
  });
}

it("keeps saving disabled until the form carries an explicit profile change", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  const save = screen.getByRole("button", { name: "Enregistrer" });

  // Then
  expect(save).toBeDisabled();

  // When
  await user.press(save);

  // Then
  expect(
    mockFetch.mock.calls.filter(([, request]) => request?.method === "PATCH"),
  ).toHaveLength(0);

  // When
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Changed");

  // Then
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();

  // When
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Original");
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeDisabled();
  expect(
    mockFetch.mock.calls.filter(([, request]) => request?.method === "PATCH"),
  ).toHaveLength(0);
});

it("refreshes the profile without changing a dirty draft or replaying a save", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Unsaved");
  mockFetch.mockClear().mockImplementation(async () =>
    json({
      ...account,
      username: "Remote_name",
      email: "updated@example.invalid",
    }),
  );

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  expect(
    await screen.findByDisplayValue("updated@example.invalid"),
  ).toBeOnTheScreen();
  expect(screen.getByDisplayValue("Unsaved")).toBeOnTheScreen();
  expect(screen.getByLabelText("Actualiser les données")).toBeEnabled();
  expect(mockFetch).toHaveBeenCalledTimes(1);
  expect(mockFetch.mock.calls[0][1]?.method).toBe("GET");
});

it("shows freshly read profile values when there is no local edit", async () => {
  // Given
  await mountProfile();
  await screen.findByDisplayValue("Original");
  mockFetch
    .mockClear()
    .mockImplementation(async () =>
      json({ ...account, username: "Remote_name" }),
    );

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  expect(await screen.findByDisplayValue("Remote_name")).toBeOnTheScreen();
  expect(mockFetch).toHaveBeenCalledTimes(1);
  expect(mockFetch.mock.calls[0][1]?.method).toBe("GET");
});

it("defers clean profile updates until native photo selection has settled", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  const selection = Promise.withResolvers<ImagePicker.ImagePickerResult>();
  jest
    .mocked(ImagePicker.launchImageLibraryAsync)
    .mockReturnValue(selection.promise);
  await user.press(screen.getByRole("button", { name: "Ajouter une photo" }));
  await act(nativeImageChoiceAction("Choisir une photo"));
  await waitFor(() =>
    expect(ImagePicker.launchImageLibraryAsync).toHaveBeenCalledTimes(1),
  );
  const key = client
    .getQueryCache()
    .findAll()
    .find(({ queryKey }) => queryKey.includes("/accounts/me"))?.queryKey;
  if (!key) {
    throw new Error("The real current-account query is missing");
  }

  mockFetch.mockResolvedValueOnce(
    json({ ...account, username: "Remote_name" }),
  );

  // When
  await act(() => client.refetchQueries({ queryKey: key, exact: true }));

  // Then: the native interaction retains the original editable snapshot.
  expect(screen.getByDisplayValue("Original")).toBeOnTheScreen();
  expect(screen.queryByDisplayValue("Remote_name")).not.toBeOnTheScreen();

  // When
  await act(() => selection.resolve({ canceled: true, assets: null }));

  // Then: RHF admits the clean value after the picker releases its interaction.
  expect(await screen.findByDisplayValue("Remote_name")).toBeOnTheScreen();
});

it("replaces the editor body with required-read recovery after an explicit refresh fails", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Unsaved");
  mockFetch.mockClear().mockRejectedValue(new Error("Network unavailable"));

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  expect(
    await screen.findByRole("alert", {
      name: "Oups, une erreur est survenue",
    }),
  ).toBeOnTheScreen();
  expect(screen.queryByLabelText("Pseudo")).not.toBeOnTheScreen();
  expect(screen.queryByDisplayValue(account.email)).not.toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "Réessayer" })).toBeEnabled();
  expect(screen.queryByText(TECHNICAL_ERROR)).not.toBeOnTheScreen();
  expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen();
  expect(mockFetch).toHaveBeenCalledTimes(1);
});

it.each(["active", "paused"] as const)(
  "restores the same dirty editor and prepared photo after %s required-read Retry",
  async (mode) => {
    // Given: Query, RHF and preparation stay real; only native image I/O and HTTP are controlled.
    const user = userEvent.setup();
    await mountProfile();
    await user.clear(await screen.findByLabelText("Pseudo"));
    await user.type(screen.getByLabelText("Pseudo"), "Unsaved");
    jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
      canceled: false,
      assets: [
        {
          uri: "file:///cache/ImagePicker/source.png",
          width: 64,
          height: 64,
        },
      ],
    });
    await user.press(screen.getByRole("button", { name: "Ajouter une photo" }));
    await act(nativeImageChoiceAction("Choisir une photo"));
    await screen.findByRole("image", { name: "Miniature : Photo de profil" });
    mockFetch.mockRejectedValue(new TypeError("Account refresh unavailable"));

    // When
    await user.press(screen.getByRole("button", { name: "Relire le compte" }));
    await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
    const retry = screen.getByRole("button", { name: "Réessayer" });
    const response = Promise.withResolvers<Response>();
    let accepted = false;
    mockFetch.mockImplementation(async (url, request) => {
      if (String(url).endsWith("/photo")) {
        return new Response(png, { headers: { "Content-Type": "image/png" } });
      }
      if (request?.method === "PATCH") {
        accepted = true;
      }
      return accepted
        ? json({ ...account, username: "Unsaved", hasPhoto: true })
        : response.promise;
    });
    if (mode === "paused") {
      onlineManager.setOnline(false);
    }
    try {
      await user.press(retry);

      // Then: the same card stays; only an actual Retry fetch shows progress.
      expect(
        screen.getByRole("alert", { name: "Oups, une erreur est survenue" }),
      ).toBeOnTheScreen();
      expect(
        screen.getByRole("button", {
          name: "Réessayer",
          busy: mode === "active",
        }),
      ).toBeOnTheScreen();
      expect(screen.queryByLabelText("Pseudo")).not.toBeOnTheScreen();
      expect(mockFile.delete).not.toHaveBeenCalled();
      expect(
        mockFetch.mock.calls.filter(
          ([, request]) => request?.method === "PATCH",
        ),
      ).toHaveLength(0);

      // When
      await act(async () => {
        onlineManager.setOnline(true);
        response.resolve(json({ ...account, username: "Remote" }));
      });

      // Then: no reset, preparation or write is invented by recovery.
      expect(await screen.findByDisplayValue("Unsaved")).toBeOnTheScreen();
      expect(
        screen.getByRole("image", { name: "Miniature : Photo de profil" }),
      ).toBeOnTheScreen();
      expect(mockFile.delete).not.toHaveBeenCalled();
      expect(ImagePicker.launchImageLibraryAsync).toHaveBeenCalledTimes(1);

      // When: only this explicit Save sends the preserved input and file.
      await user.press(screen.getByRole("button", { name: "Enregistrer" }));

      // Then
      await waitFor(() => expect(mockNavigate).toHaveBeenCalledTimes(1));
      const writes = mockFetch.mock.calls.filter(
        ([, request]) => request?.method === "PATCH",
      );
      expect(writes).toHaveLength(1);
      const body = writes[0][1]?.body as FormData;
      expect(JSON.parse(await (body.get("metadata") as Blob).text())).toEqual({
        username: "Unsaved",
        photoAction: "replace",
      });
      const image = body.get("image") as Blob;
      expect(image.type).toBe("image/png");
      expect(new Uint8Array(await image.arrayBuffer())).toEqual(png);
    } finally {
      onlineManager.setOnline(true);
      await act(() => response.resolve(json(account)));
      await waitFor(() => {
        expect(client.isFetching()).toBe(0);
        expect(publicClient.isFetching()).toBe(0);
      });
    }
  },
);

it.each([401, 403])(
  "presents an initial account refusal %s with opaque copy and owner-controlled retry",
  async (status) => {
    // Given
    const user = userEvent.setup();
    mockFetch.mockResolvedValue(json({ title: "Denied", status }, status));

    // When
    await mountProfile();

    // Then
    expect(
      await screen.findByRole("alert", {
        name: "Oups, une erreur est survenue",
      }),
    ).toBeOnTheScreen();
    expect(screen.getByRole("button", { name: "Réessayer" })).toBeEnabled();
    expect(screen.queryByLabelText("Actualiser les données")).toBeNull();
    expect(screen.queryByLabelText("Pseudo")).toBeNull();
    expect(screen.getByRole("button", { name: "Retour" })).toBeEnabled();

    // When
    const retry = Promise.withResolvers<Response>();
    mockFetch.mockClear().mockReturnValue(retry.promise);
    await user.press(screen.getByRole("button", { name: "Réessayer" }));

    // Then
    expect(mockFetch).toHaveBeenCalledTimes(1);
    expect(
      await screen.findByRole("button", { name: "Réessayer", busy: true }),
    ).toBeOnTheScreen();
    expect(screen.queryByLabelText("Actualiser les données")).toBeNull();

    // When
    await act(() => retry.resolve(json(account)));

    // Then
    expect(await screen.findByDisplayValue("Original")).toBeOnTheScreen();
    expect(screen.getByLabelText("Actualiser les données")).toBeEnabled();
    expect(mockFetch).toHaveBeenCalledTimes(1);
  },
);

it("removes a refused profile form and reopens it from current server data", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Unsaved");
  mockFetch.mockResolvedValue(json({ title: "Denied", status: 403 }, 403));

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(screen.queryByDisplayValue("Unsaved")).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();

  // When
  mockFetch.mockResolvedValue(json({ ...account, username: "Remote_name" }));
  await user.press(screen.getByRole("button", { name: "Réessayer" }));

  // Then
  await screen.findByDisplayValue("Remote_name");
  expect(screen.queryByDisplayValue("Unsaved")).not.toBeOnTheScreen();
});

it("announces the initial profile read without exposing profile commands", async () => {
  // Given
  const response = Promise.withResolvers<Response>();
  mockFetch.mockReturnValue(response.promise);

  // When
  await mountProfile();

  // Then
  expect(
    await screen.findByRole("progressbar", { name: "Chargement du profil" }),
  ).toBeOnTheScreen();
  expect(screen.getAllByRole("progressbar")).toHaveLength(1);
  expect(screen.queryByLabelText("Pseudo")).not.toBeOnTheScreen();
  expect(screen.queryByLabelText("Actualiser les données")).toBeNull();
  expect(
    screen.queryByRole("button", { name: "Enregistrer" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Supprimer mon compte" }),
  ).not.toBeOnTheScreen();

  // When
  await act(() => response.resolve(json(account)));

  // Then
  expect(await screen.findByDisplayValue("Original")).toBeOnTheScreen();
  expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen();
});

it("admits the authorized editor before its optional photo and preserves that photo on a text-only save after read failure", async () => {
  // Given
  const user = userEvent.setup();
  const photoRead = Promise.withResolvers<Response>();
  const writes: FormData[] = [];
  mockFetch.mockImplementation(async (url, request) => {
    if (request?.method === "PATCH") {
      writes.push(request.body as FormData);
      return json({ ...account, username: "Photo_draft", hasPhoto: true });
    }
    return String(url).endsWith("/photo")
      ? photoRead.promise
      : json({ ...account, hasPhoto: true });
  });

  // When
  await mountProfile();
  await screen.findByDisplayValue("Original");

  // Then
  expect(
    screen.getByRole("progressbar", { name: "Chargement de la photo" }),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Actualiser les données")).toBeEnabled();
  expect(screen.getByLabelText("Pseudo")).toHaveProp("editable", true);
  expect(
    screen.getByRole("button", { name: "Modifier la photo" }),
  ).toBeEnabled();
  expect(screen.getByRole("button", { name: "Annuler" })).toBeEnabled();
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeDisabled();

  // When
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Photo_draft");
  await act(() => photoRead.resolve(new Response(null, { status: 503 })));

  // Then
  await waitFor(() =>
    expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen(),
  );
  expect(
    screen.queryByText("Oups, une erreur est survenue"),
  ).not.toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: "Réessayer" }),
  ).not.toBeOnTheScreen();
  expect(screen.getByDisplayValue("Photo_draft")).toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  await waitFor(() => expect(writes).toHaveLength(1));
  expect(Array.from(writes[0].keys())).toEqual(["metadata"]);
  expect(JSON.parse(await (writes[0].get("metadata") as Blob).text())).toEqual({
    username: "Photo_draft",
  });
  expect(mockNavigate).toHaveBeenCalledTimes(1);
});

it.each(["loading", "error"] as const)(
  "removes a known photo without decoded artwork during initial %s only on explicit Save",
  async (phase) => {
    // Given
    const user = userEvent.setup();
    const photoRead = Promise.withResolvers<Response>();
    const writes: FormData[] = [];
    mockFetch.mockImplementation(async (url, request) => {
      if (request?.method === "PATCH") {
        writes.push(request.body as FormData);
        return json(account);
      }
      return String(url).endsWith("/photo")
        ? photoRead.promise
        : json({ ...account, hasPhoto: true });
    });
    await mountProfile();
    await screen.findByDisplayValue("Original");
    if (phase === "error") {
      await act(() => photoRead.resolve(new Response(null, { status: 503 })));
      await waitFor(() =>
        expect(screen.queryByRole("progressbar")).not.toBeOnTheScreen(),
      );
    }
    expect(
      screen.queryByRole("image", { name: "Miniature : Photo de profil" }),
    ).not.toBeOnTheScreen();

    // When
    await user.press(screen.getByRole("button", { name: "Modifier la photo" }));
    await act(nativeImageChoiceAction("Supprimer la photo"));
    if (phase === "loading") {
      await act(() => photoRead.resolve(new Response(null, { status: 503 })));
    }

    // Then: a late remote result never replaces the explicit local removal.
    expect(
      screen.getByRole("button", { name: "Ajouter une photo" }),
    ).toBeEnabled();
    expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();
    expect(writes).toHaveLength(0);
    expect(ImagePicker.launchImageLibraryAsync).not.toHaveBeenCalled();

    // When
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));

    // Then
    await waitFor(() => expect(writes).toHaveLength(1));
    expect(Array.from(writes[0].keys())).toEqual(["metadata"]);
    expect(
      JSON.parse(await (writes[0].get("metadata") as Blob).text()),
    ).toEqual({
      photoAction: "remove",
    });
  },
);

it("keeps optional photo failure at its fallback after explicit refresh without disturbing the mounted draft", async () => {
  // Given: an initial optional photo failure is silent and leaves the real form usable.
  mockFetch.mockImplementation(async (url) =>
    String(url).endsWith("/photo")
      ? new Response(null, { status: 503 })
      : json({ ...account, hasPhoto: true }),
  );
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByRole("image", { name: "Photo de profil indisponible" });
  expect(screen.queryByText(TECHNICAL_ERROR)).not.toBeOnTheScreen();
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Refresh_draft");
  mockFetch.mockClear();

  // When
  await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

  // Then
  await waitFor(() =>
    expect(screen.getByLabelText("Actualiser les données")).not.toBeBusy(),
  );
  expect(
    screen.getByRole("image", { name: "Photo de profil indisponible" }),
  ).toBeOnTheScreen();
  expect(screen.queryByText(TECHNICAL_ERROR)).not.toBeOnTheScreen();
  expect(screen.getByDisplayValue("Refresh_draft")).toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();
  expect(
    screen.queryByRole("button", { name: "Réessayer" }),
  ).not.toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([url]) => String(url).endsWith("/photo")),
  ).toHaveLength(1);
  expect(
    mockFetch.mock.calls.every(([, request]) => request?.method === "GET"),
  ).toBe(true);
});

it("preserves the active save and suspends refresh and cancellation", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Chosen");
  const save = Promise.withResolvers<Response>();
  mockFetch
    .mockClear()
    .mockImplementation(async (_url, request) =>
      request?.method === "PATCH"
        ? save.promise
        : json({ ...account, username: "Chosen" }),
    );
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));
  await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));

  // When
  await user.press(screen.getByRole("button", { name: "Annuler" }));

  // Then
  expect(
    screen.getByRole("button", { name: "Enregistrer", busy: true }),
  ).toBeDisabled();
  expect(screen.getByRole("button", { name: "Annuler" })).toBeDisabled();
  expect(screen.getByDisplayValue("Chosen")).toBeOnTheScreen();
  expect(screen.getByLabelText("Actualiser les données")).toBeDisabled();
  expect(mockNavigate).not.toHaveBeenCalled();
  expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();

  // When
  await act(() => save.resolve(json({ ...account, username: "Chosen" })));

  // Then
  await waitFor(() => expect(mockNavigate).toHaveBeenCalledTimes(1));
  expect(screen.getByDisplayValue("Chosen")).toBeOnTheScreen();
  await waitFor(() =>
    expect(screen.getByLabelText("Actualiser les données")).toBeEnabled(),
  );
});

it("uses the accepted profile result before returning from the editor", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Entered");
  mockFetch.mockImplementation(async () =>
    json({ ...account, username: "Accepted" }),
  );

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  expect(await screen.findByDisplayValue("Accepted")).toBeOnTheScreen();
  expect(screen.queryByDisplayValue("Entered")).not.toBeOnTheScreen();
  expect(mockNavigate).toHaveBeenCalledTimes(1);
  expect(mockAuth0.clearCredentials).not.toHaveBeenCalled();
});

it("keeps confirmed profile fields and newer permissions when the following account read fails", async () => {
  // Given: Query and RHF remain real, including a concurrent authorized account read.
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Chosen");
  const response = Promise.withResolvers<Response>();
  const newer = {
    ...account,
    permissions: { ...account.permissions, moderateStreamLinks: true },
  };
  mockFetch.mockImplementation(async (_url, request) =>
    request?.method === "PATCH" ? response.promise : json(newer),
  );
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));
  await user.press(screen.getByRole("button", { name: "Relire le compte" }));
  await waitFor(() =>
    expect(client.getQueryData(getGetMyAccountQueryKey())).toEqual(newer),
  );

  // When: the PATCH confirms the name with older permissions; its independent invalidation fails.
  mockFetch.mockResolvedValue(json({ title: "Unavailable", status: 503 }, 503));
  await act(() => response.resolve(json({ ...account, username: "Chosen" })));

  // Then
  await waitFor(() =>
    expect(client.getQueryState(getGetMyAccountQueryKey())?.status).toBe(
      "error",
    ),
  );
  expect(client.getQueryData(getGetMyAccountQueryKey())).toEqual({
    ...newer,
    username: "Chosen",
  });
  await screen.findByRole("alert", { name: "Oups, une erreur est survenue" });
  expect(screen.queryByDisplayValue("Chosen")).not.toBeOnTheScreen();
  expect(screen.queryByText(TECHNICAL_ERROR)).not.toBeOnTheScreen();
  expect(mockNavigate).toHaveBeenCalledTimes(1);
  expect(
    mockFetch.mock.calls.filter(([, request]) => request?.method === "PATCH"),
  ).toHaveLength(1);
});

it.each(["refused", "replaced"] as const)(
  "preserves account refresh when the profile is %s during a save",
  async (outcome) => {
    // Given
    const user = userEvent.setup();
    await mountProfile();
    await screen.findByDisplayValue("Original");
    await user.clear(screen.getByLabelText("Pseudo"));
    await user.type(screen.getByLabelText("Pseudo"), "Chosen");
    const response = Promise.withResolvers<Response>();
    const replacement = {
      ...account,
      accountId: "00000000-0000-4000-8000-000000000174",
      username: "Replacement",
    };
    mockFetch.mockImplementation(async (_url, request) =>
      request?.method === "PATCH"
        ? response.promise
        : outcome === "refused"
          ? json({ title: "Forbidden", status: 403 }, 403)
          : json(replacement),
    );
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));
    await user.press(screen.getByRole("button", { name: "Relire le compte" }));
    await waitFor(() =>
      expect(client.getQueryData(getGetMyAccountQueryKey())).toEqual(
        outcome === "refused" ? null : replacement,
      ),
    );
    const read = Promise.withResolvers<Response>();
    mockFetch.mockClear().mockReturnValueOnce(read.promise);
    if (outcome === "replaced") {
      await screen.findByDisplayValue("Replacement");
      const refresh = screen.getByLabelText("Actualiser les données");
      expect(refresh).toBeEnabled();
      await fireEvent(refresh, "refresh");
      await waitFor(() => expect(mockFetch).toHaveBeenCalledTimes(1));
    }

    // When
    await act(() => response.resolve(json({ ...account, username: "Chosen" })));

    // Then the save can recover a missing account but cannot restart the replacement's read.
    await waitFor(() => expect(client.isMutating()).toBe(0));
    expect(mockFetch).toHaveBeenCalledTimes(1);
    expect(client.getQueryData(getGetMyAccountQueryKey())).toEqual(
      outcome === "refused" ? null : replacement,
    );
    expect(screen.queryByDisplayValue("Chosen")).not.toBeOnTheScreen();
    expect(mockNavigate).not.toHaveBeenCalled();

    // When
    await act(() =>
      read.resolve(json({ ...replacement, username: "Refreshed" })),
    );

    // Then
    expect(await screen.findByDisplayValue("Refreshed")).toBeOnTheScreen();
  },
);

it.each(["keep", "replace"] as const)(
  "refreshes the displayed remote photo while preserving a %s draft",
  async (intent) => {
    // Given
    mockFetch.mockImplementation(async (url) =>
      String(url).endsWith("/photo")
        ? new Response(png, { headers: { "Content-Type": "image/png" } })
        : json({ ...account, hasPhoto: true }),
    );
    const previousReader = Object.getOwnPropertyDescriptor(
      globalThis,
      "FileReader",
    );
    const nativeRead = jest.fn();

    /** Controls only binary-to-URI conversion, so each accepted photo read is observable in the inline image. */
    class PhotoReader {
      result = "";
      onload?: () => void;

      /** Publishes the converted URI while keeping real Fetch and Query ownership. */
      readAsDataURL() {
        nativeRead();
        this.result = `data:image/png;base64,photo${nativeRead.mock.calls.length}`;
        this.onload?.();
      }
    }

    Object.defineProperty(globalThis, "FileReader", {
      configurable: true,
      value: PhotoReader,
    });
    try {
      const user = userEvent.setup();
      await mountProfile();
      await screen.findByDisplayValue("Original");
      await screen.findByRole("image", { name: "Miniature : Photo de profil" });
      if (intent === "replace") {
        jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
          canceled: false,
          assets: [
            {
              uri: "file:///cache/ImagePicker/source.png",
              width: 64,
              height: 64,
            },
          ],
        });
        await user.press(
          screen.getByRole("button", { name: "Modifier la photo" }),
        );
        await act(nativeImageChoiceAction("Choisir une photo"));
        await waitFor(() =>
          expect(
            screen.getByRole("button", { name: "Enregistrer" }),
          ).toBeEnabled(),
        );
      }
      mockFetch.mockClear();

      // When
      await fireEvent(
        screen.getByLabelText("Actualiser les données"),
        "refresh",
      );
      await waitFor(() =>
        expect(screen.getByLabelText("Actualiser les données")).not.toBeBusy(),
      );
      // Then
      await waitFor(() =>
        expect(
          screen.getByRole("image", {
            name: "Miniature : Photo de profil",
          }),
        ).toHaveProp("source", [
          {
            uri:
              intent === "keep"
                ? "data:image/png;base64,photo2"
                : "file:///prepared.png",
          },
        ]),
      );
      expect(mockFetch).toHaveBeenCalledTimes(intent === "keep" ? 2 : 1);
      expect(
        mockFetch.mock.calls.every(([, request]) => request?.method === "GET"),
      ).toBe(true);
      expect(mockFile.delete).not.toHaveBeenCalled();
    } finally {
      await cleanup();
      if (previousReader) {
        Object.defineProperty(globalThis, "FileReader", previousReader);
      } else {
        delete (globalThis as { FileReader?: unknown }).FileReader;
      }
    }
  },
);

it("removes a refused remote photo until a successful photo read without treating failure as an empty profile", async () => {
  // Given
  const previousReader = Object.getOwnPropertyDescriptor(
    globalThis,
    "FileReader",
  );

  /** Supplies only the native binary decoder result; HTTP, Query and the profile remain real. */
  class PhotoReader {
    result = "data:image/png;base64,remote";
    onload?: () => void;

    /** Completes an accepted inline image read without invoking native I/O in Jest. */
    readAsDataURL() {
      this.onload?.();
    }
  }

  Object.defineProperty(globalThis, "FileReader", {
    configurable: true,
    value: PhotoReader,
  });
  let photoStatus = 200;
  mockFetch.mockImplementation(async (url) => {
    if (!String(url).endsWith("/photo")) {
      return json({ ...account, hasPhoto: true });
    }
    return photoStatus === 200
      ? new Response(png, { headers: { "Content-Type": "image/png" } })
      : json({ title: "Unavailable", status: photoStatus }, photoStatus);
  });
  try {
    await mountProfile();
    await screen.findByDisplayValue("Original");
    await screen.findByRole("image", { name: "Miniature : Photo de profil" });

    // When
    photoStatus = 403;
    await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

    // Then
    expect(
      await screen.findByRole("image", {
        name: "Photo de profil indisponible",
      }),
    ).toBeOnTheScreen();
    expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("image", { name: "Miniature : Photo de profil" }),
    ).toBeNull();
    expect(screen.getByLabelText("Pseudo")).toBeEnabled();
    expect(screen.queryByText("Oups, une erreur est survenue")).toBeNull();

    // When
    photoStatus = 503;
    await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");
    await waitFor(() => expect(client.isFetching()).toBe(0));

    // Then
    expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("image", { name: "Miniature : Photo de profil" }),
    ).toBeNull();

    // When
    photoStatus = 200;
    await fireEvent(screen.getByLabelText("Actualiser les données"), "refresh");

    // Then
    expect(
      await screen.findByRole("image", { name: "Miniature : Photo de profil" }),
    ).toBeOnTheScreen();
    expect(screen.queryByText("Oups, une erreur est survenue")).toBeNull();
  } finally {
    await cleanup();
    if (previousReader) {
      Object.defineProperty(globalThis, "FileReader", previousReader);
    } else {
      delete (globalThis as { FileReader?: unknown }).FileReader;
    }
  }
});

it("sends one atomic multipart save with JSON metadata and no omitted photo", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  mockFetch.mockImplementation(async (_url, request) =>
    json(
      request?.method === "PATCH"
        ? { ...account, username: "Chosen" }
        : account,
    ),
  );
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "  Chosen  ");

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  await waitFor(() =>
    expect(
      screen.getByRole("button", { name: "Enregistrer", busy: false }),
    ).toBeDisabled(),
  );
  const writes = mockFetch.mock.calls.filter(
    ([, request]) => request?.method === "PATCH",
  );
  expect(writes).toHaveLength(1);
  const body = writes[0][1]?.body;
  expect(body).toBeInstanceOf(FormData);
  const entries = [...(body as FormData).entries()];
  expect(entries).toHaveLength(1);
  expect(entries[0][0]).toBe("metadata");
  expect(entries[0][1]).toBeInstanceOf(Blob);
  expect((entries[0][1] as Blob).type).toBe("application/json");
  expect(await (entries[0][1] as Blob).text()).toBe('{"username":"Chosen"}');
});

it.each([
  { status: 422, type: "invalid-image" },
  { status: 415, type: "unsupported-media-type" },
])(
  "routes $type to the photo field and keeps the username",
  async ({ status, type }) => {
    // Given: real form, Query and decoded Problem Details; only HTTPS is controlled.
    const user = userEvent.setup();
    await mountProfile();
    await screen.findByDisplayValue("Original");
    await user.clear(screen.getByLabelText("Pseudo"));
    await user.type(screen.getByLabelText("Pseudo"), "Chosen");
    mockFetch.mockImplementation(async (_url, request) =>
      request?.method === "PATCH"
        ? json(
            { type: `urn:blockout:problem:${type}`, title: "Rejected", status },
            status,
          )
        : json(account),
    );

    // When
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));

    // Then
    expect(
      await screen.findByText(
        "Cette photo ne peut pas être enregistrée. Choisissez une autre image.",
      ),
    ).toBeOnTheScreen();
    expect(screen.getByDisplayValue("Chosen")).toBeOnTheScreen();
    expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();
    expect(screen.queryByText(TECHNICAL_ERROR)).not.toBeOnTheScreen();
    expect(
      mockFetch.mock.calls.filter(([, request]) => request?.method === "PATCH"),
    ).toHaveLength(1);
  },
);

it("shows the photo size toast when the server rejects an upload", async () => {
  // Given: the native picker supplies an admissible local file and the server refuses its upload.
  const user = userEvent.setup();
  jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
    canceled: false,
    assets: [
      { uri: "file:///cache/ImagePicker/source.png", width: 64, height: 64 },
    ],
  });
  await mountProfile();
  await user.clear(await screen.findByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Chosen");
  await user.press(screen.getByRole("button", { name: "Ajouter une photo" }));
  await act(nativeImageChoiceAction("Choisir une photo"));
  await screen.findByRole("image", { name: "Miniature : Photo de profil" });
  mockFetch.mockImplementation(async (_url, request) =>
    request?.method === "PATCH"
      ? json(
          {
            type: "urn:blockout:problem:payload-too-large",
            title: "Rejected",
            status: 413,
          },
          413,
        )
      : json(account),
  );

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  expect(
    await screen.findByRole("alert", {
      name: "La photo dépasse la limite de 5 Mio.",
    }),
  ).toBeOnTheScreen();
  expect(screen.getByDisplayValue("Chosen")).toBeOnTheScreen();
  expect(
    screen.getByRole("image", { name: "Miniature : Photo de profil" }),
  ).toBeOnTheScreen();
  expect(screen.getByRole("button", { name: "Enregistrer" })).toBeEnabled();
});

it("retains a dirty draft on background refetch and whole-save username refusal", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "My_draft");
  const key = client
    .getQueryCache()
    .findAll()
    .find(({ queryKey }) => queryKey.includes("/accounts/me"))?.queryKey;
  if (!key) {
    throw new Error("The real current-account query is missing");
  }
  mockFetch.mockResolvedValueOnce(
    json({ ...account, username: "Other_device" }),
  );
  await act(() => client.refetchQueries({ queryKey: key, exact: true }));
  mockFetch.mockImplementation(async (_url, request) =>
    request?.method === "PATCH"
      ? json(
          {
            type: "urn:blockout:problem:username-unavailable",
            title: "Conflict",
            status: 409,
          },
          409,
        )
      : json({ ...account, username: "Other_device" }),
  );

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  await screen.findByText("Ce pseudo est déjà utilisé.");
  expect(screen.getByDisplayValue("My_draft")).toBeOnTheScreen();
  expect(client.getQueryData(key)).toMatchObject({ username: "Other_device" });

  // When
  mockFetch.mockResolvedValueOnce(json({ ...account, username: "Newer_name" }));
  await act(() => client.refetchQueries({ queryKey: key, exact: true }));

  // Then: a new accepted read does not erase the field refusal or dirty input.
  expect(screen.getByText("Ce pseudo est déjà utilisé.")).toBeOnTheScreen();
  expect(screen.getByDisplayValue("My_draft")).toBeOnTheScreen();
});

it.each<{
  outcome: string;
  select: () => Promise<ImagePicker.ImagePickerResult>;
  failed: boolean;
}>([
  {
    outcome: "cancellation",
    select: async () => ({ canceled: true, assets: null }),
    failed: false,
  },
  {
    outcome: "permission refusal",
    select: async () => {
      throw new Error("Permission denied");
    },
    failed: true,
  },
  {
    outcome: "confirmation without an image",
    select: async () => ({ canceled: false, assets: [] }),
    failed: true,
  },
])(
  "preserves the profile photo draft after $outcome",
  async ({ select, failed }) => {
    // Given
    const user = userEvent.setup();
    jest
      .mocked(ImagePicker.launchImageLibraryAsync)
      .mockResolvedValueOnce({
        canceled: false,
        assets: [
          {
            uri: "file:///cache/ImagePicker/source.png",
            width: 64,
            height: 64,
          },
        ],
      })
      .mockImplementationOnce(select);
    await mountProfile();
    await user.clear(await screen.findByLabelText("Pseudo"));
    await user.type(screen.getByLabelText("Pseudo"), "My_draft");
    await user.press(screen.getByRole("button", { name: "Ajouter une photo" }));
    await act(nativeImageChoiceAction("Choisir une photo"));
    await screen.findByRole("image", { name: "Miniature : Photo de profil" });

    // When
    await user.press(screen.getByRole("button", { name: "Modifier la photo" }));
    await act(nativeImageChoiceAction("Choisir une photo"));

    // Then
    if (failed) {
      expect(await screen.findByText(TECHNICAL_ERROR)).toBeOnTheScreen();
    } else {
      expect(screen.queryByText(TECHNICAL_ERROR)).not.toBeOnTheScreen();
    }
    expect(screen.getByDisplayValue("My_draft")).toBeOnTheScreen();
    expect(
      screen.getByRole("image", { name: "Miniature : Photo de profil" }),
    ).toBeOnTheScreen();
    expect(mockFile.delete).not.toHaveBeenCalled();
    expect(
      mockFetch.mock.calls.some(([, request]) => request?.method === "PATCH"),
    ).toBe(false);
  },
);

it("shows the size toast for a picked photo one byte over 5 MiB", async () => {
  // Given: the native picker delivers a PNG and the file reports its actual byte size.
  const user = userEvent.setup();
  jest.mocked(File).mockReturnValueOnce({
    ...mockPickedFile,
    size: 5 * 1024 * 1024 + 1,
  } as unknown as File);
  jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
    canceled: false,
    assets: [
      { uri: "file:///cache/ImagePicker/large.png", width: 1800, height: 1800 },
    ],
  });
  await mountProfile();
  await user.clear(await screen.findByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "Chosen");

  // When
  await user.press(screen.getByRole("button", { name: "Ajouter une photo" }));
  await act(nativeImageChoiceAction("Choisir une photo"));

  // Then
  expect(
    await screen.findByRole("alert", {
      name: "La photo dépasse la limite de 5 Mio.",
    }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByText("Choisissez une image PNG ou JPEG de 5 Mio maximum."),
  ).not.toBeOnTheScreen();
  expect(screen.getByDisplayValue("Chosen")).toBeOnTheScreen();
  expect(mockPickedFile.copy).not.toHaveBeenCalled();
});

it("keeps dirty input and ordinary failure feedback after a lost save response", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  await user.clear(screen.getByLabelText("Pseudo"));
  await user.type(screen.getByLabelText("Pseudo"), "My_draft");
  mockFetch.mockImplementation(async (_url, request) => {
    if (request?.method === "PATCH") {
      throw new TypeError("Lost response");
    }
    return json({ ...account, username: "Saved_remotely" });
  });

  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  await screen.findByText(TECHNICAL_ERROR);
  expect(screen.getByDisplayValue("My_draft")).toBeOnTheScreen();
  expect(
    mockFetch.mock.calls.filter(([, request]) => request?.method === "PATCH"),
  ).toHaveLength(1);
  expect(screen.queryByText("Profil enregistré.")).not.toBeOnTheScreen();
  expect(mockNavigate).not.toHaveBeenCalled();
});

it("saves the returned rectangular photo and then removes it on explicit saves", async () => {
  // Given
  const user = userEvent.setup();
  const photoKey = getGetAccountPhotoQueryKey(account.accountId);
  const replacementUri = "data:image/png;base64,replacement";
  jest
    .spyOn(nativePreview, "binaryImagePreview")
    .mockResolvedValueOnce("data:image/png;base64,original")
    .mockResolvedValue(replacementUri);
  const bodies: FormData[] = [];
  const freshPhoto = Promise.withResolvers<Response>();

  function imageResponse() {
    return new Response(png, { headers: { "Content-Type": "image/png" } });
  }

  mockFetch.mockImplementation(async (url, request) => {
    if (request?.method === "PATCH") {
      bodies.push(request.body as FormData);
    }
    if (String(url).endsWith("/photo")) {
      return bodies.length === 0 ? imageResponse() : freshPhoto.promise;
    }
    return json({ ...account, hasPhoto: bodies.length < 2 });
  });
  await mountProfile();
  await screen.findByRole("image", { name: "Miniature : Photo de profil" });
  jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
    canceled: false,
    assets: [
      { uri: "file:///cache/ImagePicker/source.png", width: 64, height: 96 },
    ],
  });
  await user.press(screen.getByRole("button", { name: "Modifier la photo" }));
  await act(nativeImageChoiceAction("Choisir une photo"));
  await screen.findByRole("image", { name: "Miniature : Photo de profil" });
  expect(ImagePicker.launchImageLibraryAsync).toHaveBeenCalledWith(
    expect.objectContaining({
      mediaTypes: ["images"],
      allowsEditing: true,
      aspect: [1, 1],
      allowsMultipleSelection: false,
    }),
  );
  expect(
    mockFetch.mock.calls.some(([, request]) => request?.method === "PATCH"),
  ).toBe(false);
  // When
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then: confirmation releases the original bytes while the new preview loads.
  await waitFor(() => expect(mockNavigate).toHaveBeenCalledTimes(1));
  expect(client.getQueryData(photoKey)).toBeNull();
  await act(() => freshPhoto.resolve(imageResponse()));
  expect(
    await screen.findByRole("image", { name: "Miniature : Photo de profil" }),
  ).toHaveProp("source", [{ uri: replacementUri }]);

  // When
  await user.press(screen.getByRole("button", { name: "Modifier la photo" }));
  await act(nativeImageChoiceAction("Supprimer la photo"));
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));

  // Then
  await waitFor(() => expect(mockNavigate).toHaveBeenCalledTimes(2));
  expect(bodies).toHaveLength(2);
  expect(client.getQueryData(photoKey)).toBeNull();
  const replace = [...bodies[0].entries()];
  expect(await (replace[0][1] as Blob).text()).toBe(
    '{"photoAction":"replace"}',
  );
  expect(replace[1][0]).toBe("image");
  expect(replace[1][1]).toBeInstanceOf(Blob);
  expect((replace[1][1] as Blob).type).toBe("image/png");
  expect((replace[1][1] as Blob).size).toBe(mockFile.size);
  const remove = [...bodies[1].entries()];
  expect(remove).toHaveLength(1);
  expect(await (remove[0][1] as Blob).text()).toBe('{"photoAction":"remove"}');
  expect(mockFile.delete).toHaveBeenCalledTimes(1);
});

it.each([
  {
    username: "Chosen",
    metadata: { username: "Chosen", photoAction: "replace" },
  },
  { username: "Original", metadata: { photoAction: "replace" } },
])(
  "sends only the current dirty username with photo replacement: $username",
  async ({ username, metadata }) => {
    // Given
    const user = userEvent.setup();
    await mountProfile();
    await screen.findByDisplayValue("Original");
    await user.clear(screen.getByLabelText("Pseudo"));
    await user.type(screen.getByLabelText("Pseudo"), "Temporary");
    await user.clear(screen.getByLabelText("Pseudo"));
    await user.type(screen.getByLabelText("Pseudo"), username);
    jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
      canceled: false,
      assets: [
        { uri: "file:///cache/ImagePicker/source.png", width: 64, height: 64 },
      ],
    });
    await user.press(screen.getByRole("button", { name: "Ajouter une photo" }));
    await act(nativeImageChoiceAction("Choisir une photo"));
    await screen.findByRole("image", { name: "Miniature : Photo de profil" });

    // When
    await user.press(screen.getByRole("button", { name: "Enregistrer" }));

    // Then
    await waitFor(() =>
      expect(
        screen.getByRole("button", { name: "Enregistrer", busy: false }),
      ).toBeDisabled(),
    );
    const writes = mockFetch.mock.calls.filter(
      ([, request]) => request?.method === "PATCH",
    );
    expect(writes).toHaveLength(1);
    const body = writes[0][1]?.body as FormData;
    const encodedMetadata = body.get("metadata") as Blob;
    expect(JSON.parse(await encodedMetadata.text())).toEqual(metadata);
  },
);

it("retains the previous prepared choice and username when another preparation fails", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
    canceled: false,
    assets: [
      { uri: "file:///cache/ImagePicker/source.png", width: 64, height: 64 },
    ],
  });
  await user.press(screen.getByRole("button", { name: "Ajouter une photo" }));
  await act(nativeImageChoiceAction("Choisir une photo"));
  await screen.findByRole("image", { name: "Miniature : Photo de profil" });
  const failedCopy = {
    uri: "file:///failed-copy.png",
    exists: true,
    delete: jest.fn(),
  };
  jest
    .mocked(File)
    .mockImplementation(
      (...parts) =>
        (parts.length === 1 ? mockPickedFile : failedCopy) as unknown as File,
    );
  mockPickedFile.copy.mockRejectedValue(new Error("Native failure"));

  // When
  await user.press(screen.getByRole("button", { name: "Modifier la photo" }));
  await act(nativeImageChoiceAction("Choisir une photo"));

  // Then
  await screen.findByText(TECHNICAL_ERROR);
  expect(
    screen.getByRole("image", { name: "Miniature : Photo de profil" }),
  ).toBeOnTheScreen();
  expect(screen.getByDisplayValue("Original")).toBeOnTheScreen();
  expect(mockFile.delete).not.toHaveBeenCalled();
  expect(failedCopy.delete).toHaveBeenCalledTimes(1);
});

it.each(["preparation", "save"])(
  "rejects delayed %s results after returning to the same account",
  async (operation) => {
    // Given
    const user = userEvent.setup();
    await mountProfile();
    await screen.findByDisplayValue("Original");
    let finish: () => void = () => {
      throw new Error("Deferred native/HTTP boundary not reached");
    };
    if (operation === "preparation") {
      jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
        canceled: false,
        assets: [
          {
            uri: "file:///cache/ImagePicker/source.png",
            width: 64,
            height: 64,
          },
        ],
      });
      mockPickedFile.copy.mockImplementation(
        () =>
          new Promise((resolve) => {
            finish = () => resolve(undefined);
          }),
      );
      await user.press(
        screen.getByRole("button", { name: "Ajouter une photo" }),
      );
      await act(nativeImageChoiceAction("Choisir une photo"));
    } else {
      await user.clear(screen.getByLabelText("Pseudo"));
      await user.type(screen.getByLabelText("Pseudo"), "Unsaved");
      mockFetch.mockImplementation(async (_url, request) =>
        request?.method === "PATCH"
          ? new Promise((resolve) => {
              finish = () =>
                resolve(json({ ...account, username: "Stale_name" }));
            })
          : json(account),
      );
      await user.press(screen.getByRole("button", { name: "Enregistrer" }));
    }
    await user.press(
      screen.getByRole("button", { name: "Quitter la session" }),
    );
    await user.press(screen.getByRole("button", { name: "Revenir au compte" }));
    await screen.findByDisplayValue("Original");

    // When
    await act(async () => finish());

    // Then
    expect(screen.getByDisplayValue("Original")).toBeOnTheScreen();
    expect(screen.queryByDisplayValue("Stale_name")).not.toBeOnTheScreen();
    expect(
      screen.queryByRole("image", { name: "Miniature : Photo de profil" }),
    ).not.toBeOnTheScreen();
    expect(screen.queryByText("Profil enregistré.")).not.toBeOnTheScreen();
    expect(mockNavigate).not.toHaveBeenCalled();
    if (operation === "preparation") {
      expect(mockFile.delete).toHaveBeenCalledTimes(1);
    }
  },
);

it.each(["unmount", "session"])(
  "deletes a prepared profile draft on %s",
  async (exit) => {
    // Given
    // Native File.exists changes after deletion; repeated cleanup must not delete an absent file.
    mockFile.delete.mockImplementation(() => {
      mockFile.exists = false;
    });
    const user = userEvent.setup();
    await mountProfile();
    await screen.findByDisplayValue("Original");
    jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
      canceled: false,
      assets: [
        { uri: "file:///cache/ImagePicker/source.png", width: 64, height: 64 },
      ],
    });
    await user.press(screen.getByRole("button", { name: "Ajouter une photo" }));
    await act(nativeImageChoiceAction("Choisir une photo"));
    await screen.findByRole("image", { name: "Miniature : Photo de profil" });

    // When
    if (exit === "unmount") {
      await screen.unmount();
    } else {
      await user.press(
        screen.getByRole("button", { name: "Quitter la session" }),
      );
    }

    // Then
    expect(mockFile.delete.mock.calls).toEqual([[]]);
  },
);

it("deletes the replaced profile copy while preserving the new draft", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  const replacement = Object.assign(new Blob([png], { type: "image/png" }), {
    uri: "file:///replacement.png",
    exists: true,
    delete: jest.fn(),
  });
  jest.mocked(File).mockImplementation((...parts) => {
    if (parts.length === 1) {
      return mockPickedFile as unknown as File;
    }
    return (mockPickedFile.copy.mock.calls.length === 0
      ? mockFile
      : replacement) as unknown as File;
  });
  jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
    canceled: false,
    assets: [
      { uri: "file:///cache/ImagePicker/source.png", width: 64, height: 64 },
    ],
  });
  await user.press(screen.getByRole("button", { name: "Ajouter une photo" }));
  await act(nativeImageChoiceAction("Choisir une photo"));
  await screen.findByRole("image", { name: "Miniature : Photo de profil" });

  // When
  await user.press(screen.getByRole("button", { name: "Modifier la photo" }));
  await act(nativeImageChoiceAction("Choisir une photo"));

  // Then
  await waitFor(() => expect(mockFile.delete).toHaveBeenCalledTimes(1));
  expect(replacement.delete).not.toHaveBeenCalled();
  expect(
    screen.getByRole("image", { name: "Miniature : Photo de profil" }),
  ).toBeOnTheScreen();
});

it("keeps a sent profile file until its upload settles after sign-out", async () => {
  // Given
  const user = userEvent.setup();
  await mountProfile();
  await screen.findByDisplayValue("Original");
  jest.mocked(ImagePicker.launchImageLibraryAsync).mockResolvedValue({
    canceled: false,
    assets: [
      { uri: "file:///cache/ImagePicker/source.png", width: 64, height: 64 },
    ],
  });
  await user.press(screen.getByRole("button", { name: "Ajouter une photo" }));
  await act(nativeImageChoiceAction("Choisir une photo"));
  await screen.findByRole("image", { name: "Miniature : Photo de profil" });
  const response = Promise.withResolvers<Response>();
  mockFetch.mockImplementation(async (_url, request) =>
    request?.method === "PATCH" ? response.promise : json(account),
  );
  await user.press(screen.getByRole("button", { name: "Enregistrer" }));
  await waitFor(() =>
    expect(
      mockFetch.mock.calls.some(([, request]) => request?.method === "PATCH"),
    ).toBe(true),
  );

  // When
  await user.press(screen.getByRole("button", { name: "Quitter la session" }));

  // Then
  expect(mockFile.delete).not.toHaveBeenCalled();

  // When
  await act(async () => response.resolve(json(account)));

  // Then
  await waitFor(() => expect(mockFile.delete).toHaveBeenCalledTimes(1));
  expect(screen.queryByText("Profil enregistré.")).not.toBeOnTheScreen();
  expect(mockNavigate).not.toHaveBeenCalled();
});

/** Captures the real private client while the fixture retains its separate public-cache owner for cleanup. */
function PrivateQueries({ children }: Readonly<PropsWithChildren>) {
  const privateClient = useQueryClient();
  // Configure deterministic failure presentation before child Query observers mount.
  privateClient.setQueryDefaults([], { retry: false, gcTime: Infinity });
  privateClient.setMutationDefaults([], { gcTime: Infinity });
  useLayoutEffect(() => {
    client = privateClient;
  }, [privateClient]);
  return children;
}
