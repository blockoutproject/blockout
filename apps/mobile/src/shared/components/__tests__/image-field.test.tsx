import { ActionFeedbackProvider } from "../action-feedback";
import { TECHNICAL_ERROR } from "../error-copy";
import {
  act,
  fireEvent,
  render,
  renderHook,
  screen,
  userEvent,
} from "@testing-library/react-native";
import * as ImagePicker from "expo-image-picker";
import type { PropsWithChildren } from "react";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { ContentModalVisibility } from "@/shared/native/content-modal";
import {
  ImageField as ImageFieldControl,
  type ImageFieldProps,
} from "../image-field";
import {
  useImageSelection,
  type ImageSelectionOptions,
} from "@/shared/images/use-image-selection";

jest.mock("expo-image-picker", () => ({
  ...jest.requireActual("expo-image-picker"),
  launchImageLibraryAsync: jest.fn(),
}));
jest.mock("expo-file-system", () => ({
  File: jest.fn((uri: string) => ({
    uri,
    get exists() {
      return !mockDeletedFiles.has(uri);
    },
    delete: () => {
      mockDeletedFiles.add(uri);
      mockDeleteFile(uri);
    },
  })),
  Paths: {
    cache: { uri: "file:///cache/" },
    normalize: jest.requireActual("expo-file-system").Paths.normalize,
  },
}));
jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
// Separate File handles observe the same native path after deletion.
const mockDeletedFiles = new Set<string>();
const mockDeleteFile = jest.fn<void, [string]>();
const launch = jest.mocked(ImagePicker.launchImageLibraryAsync);
const modalVisibility = jest.fn();
const logo = {
  id: "club-logo",
  uri: "file:///logo.png",
  label: "Logo du club",
};
const photo: ImagePicker.ImagePickerAsset = {
  uri: "file:///cache/ImagePicker/selection.jpg",
  width: 1200,
  height: 800,
  mimeType: "image/jpeg",
  fileSize: 2048,
};

/** Test host composes the real selection owner and controlled field; only native I/O is doubled. */
function ImageField({
  onSelect,
  canSelect,
  multiple,
  selectionLimit,
  ...props
}: Readonly<
  Omit<ImageFieldProps, "selection"> & Omit<ImageSelectionOptions, "mode">
>) {
  const selection = useImageSelection({
    mode: multiple ? "multiple" : "single",
    onSelect,
    canSelect,
    selectionLimit,
  });
  return (
    <ImageFieldControl {...props} multiple={multiple} selection={selection} />
  );
}

/** Mounts only the image control's required providers; each scenario supplies its native results and callbacks. */
function renderField(
  props: Partial<Omit<ImageFieldProps, "selection">> &
    Omit<ImageSelectionOptions, "mode">,
) {
  return render(
    <MediaProviders>
      <ImageField label="Logo" images={[]} {...props} />
    </MediaProviders>,
  );
}

beforeEach(() => {
  mockDeletedFiles.clear();
  launch.mockReset();
  mockDeleteFile.mockReset();
});

it("loans native image copies without imposing cropping and releases them after acceptance", async () => {
  // Given
  launch.mockResolvedValue({ canceled: false, assets: [photo] });
  const user = userEvent.setup();
  const onSelect = jest.fn();
  await renderField({ onSelect });

  // When
  await user.press(screen.getByRole("button", { name: "Choisir une image" }));

  // Then
  expect(launch).toHaveBeenCalledWith(
    expect.objectContaining({
      mediaTypes: ["images"],
      preferredAssetRepresentationMode:
        ImagePicker.UIImagePickerPreferredAssetRepresentationMode.Compatible,
      allowsEditing: false,
      allowsMultipleSelection: false,
    }),
  );
  expect(onSelect).toHaveBeenCalledWith([photo], undefined);
  expect(mockDeleteFile).toHaveBeenCalledWith(photo.uri);
  expect(
    screen.queryByRole("image", { name: "Miniature : Logo du club" }),
  ).not.toBeOnTheScreen();
});

it("opens one native picker when selection is requested twice before a render", async () => {
  // Given - the public selection owner must also reject duplicate native dispatch without a field rerender.
  const picker = Promise.withResolvers<ImagePicker.ImagePickerResult>();
  launch.mockReturnValue(picker.promise);
  const onSelect = jest.fn();
  const { result } = await renderHook(
    () => useImageSelection({ mode: "single", onSelect }),
    { wrapper: MediaProviders },
  );

  // When
  await act(async () => {
    result.current.select();
    result.current.select();
  });

  // Then
  expect(launch).toHaveBeenCalledTimes(1);
  expect(result.current.pending).toBe(true);

  // When
  await act(async () => picker.resolve({ canceled: false, assets: [photo] }));

  // Then
  expect(onSelect).toHaveBeenCalledWith([photo], undefined);
  expect(mockDeleteFile).toHaveBeenCalledWith(photo.uri);
  expect(result.current.pending).toBe(false);
});

it("respects the caller's selection admission and allows a later explicit attempt", async () => {
  // Given
  launch.mockResolvedValue({ canceled: false, assets: [photo] });
  const onSelect = jest.fn();
  const view = await renderHook(
    ({ admitted }: { admitted: boolean }) =>
      useImageSelection({
        mode: "single",
        canSelect: () => admitted,
        onSelect,
      }),
    { wrapper: MediaProviders, initialProps: { admitted: false } },
  );

  // When
  await act(() => view.result.current.select());

  // Then
  expect(launch).not.toHaveBeenCalled();
  expect(onSelect).not.toHaveBeenCalled();

  // When
  await view.rerender({ admitted: true });
  await act(() => view.result.current.select());

  // Then
  expect(launch).toHaveBeenCalledTimes(1);
  expect(onSelect).toHaveBeenCalledWith([photo], undefined);
});

it("preserves the existing image when native selection is cancelled", async () => {
  // Given
  launch.mockResolvedValue({ canceled: true, assets: null });
  const user = userEvent.setup();
  const onSelect = jest.fn();
  const onRemove = jest.fn();
  await renderField({
    onSelect,
    onRemove,
    images: [logo],
  });

  // When
  await user.press(
    screen.getByRole("button", { name: "Changer l’image : Logo du club" }),
  );

  // Then
  expect(onSelect).not.toHaveBeenCalled();
  expect(onRemove).not.toHaveBeenCalled();
  expect(mockDeleteFile).not.toHaveBeenCalled();
  expect(
    screen.getByRole("image", { name: "Miniature : Logo du club" }),
  ).toBeOnTheScreen();
});

it("keeps selection usable after native permission refusal without disclosing provider text", async () => {
  // Given
  launch.mockRejectedValueOnce(
    Object.assign(new Error("private path/provider detail"), {
      code: "ERR_USER_REJECTED_PERMISSIONS",
    }),
  );
  const user = userEvent.setup();
  const onSelect = jest.fn();
  await renderField({ onSelect, images: [logo] });

  // When
  await user.press(
    screen.getByRole("button", { name: "Changer l’image : Logo du club" }),
  );

  // Then
  expect(await screen.findByRole("alert")).toHaveTextContent(TECHNICAL_ERROR);
  expect(modalVisibility).toHaveBeenLastCalledWith(false);
  expect(screen.queryByText(/private path/)).not.toBeOnTheScreen();
  expect(onSelect).not.toHaveBeenCalled();
  expect(
    screen.getByRole("button", {
      name: "Changer l’image : Logo du club",
      disabled: false,
    }),
  ).toBeOnTheScreen();
});

it("keeps the attachment passive without changing caller values", async () => {
  // Given
  const user = userEvent.setup();
  const onSelect = jest.fn();
  const onRemove = jest.fn();
  await renderField({ onSelect, onRemove, images: [logo] });

  // When
  await user.press(
    screen.getByRole("image", { name: "Miniature : Logo du club" }),
  );

  // Then
  expect(
    screen.getByRole("image", { name: "Miniature : Logo du club" }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByRole("button", { name: /Aperçu|Fermer/ }),
  ).not.toBeOnTheScreen();
  expect(onSelect).not.toHaveBeenCalled();
  expect(onRemove).not.toHaveBeenCalled();
});

it("replaces a specific image and delegates automatic-logo restoration meaning", async () => {
  // Given
  launch.mockResolvedValue({ canceled: false, assets: [photo] });
  const user = userEvent.setup();
  const onSelect = jest.fn();
  const onRemove = jest.fn();
  await renderField({
    onSelect,
    onRemove,
    images: [logo],
    removeLabel: "Rétablir le logo automatique",
  });

  // When
  await user.press(
    screen.getByRole("button", { name: "Changer l’image : Logo du club" }),
  );
  await user.press(
    screen.getByRole("button", {
      name: "Rétablir le logo automatique : Logo du club",
    }),
  );

  // Then
  expect(onSelect).toHaveBeenCalledWith([photo], logo.id);
  expect(onRemove).toHaveBeenCalledWith(logo.id);
  expect(
    screen.getByRole("image", { name: "Miniature : Logo du club" }),
  ).toBeOnTheScreen();
});

it("selects multiple additions and only one image for a replacement", async () => {
  // Given
  const replacement = {
    ...photo,
    uri: "file:///cache/ImagePicker/replacement.jpg",
  };
  launch
    .mockResolvedValueOnce({ canceled: false, assets: [photo] })
    .mockResolvedValueOnce({ canceled: false, assets: [replacement] });
  const user = userEvent.setup();
  await renderField({
    onSelect: jest.fn(),
    images: [logo],
    multiple: true,
    selectionLimit: 4,
    chooseLabel: "Ajouter des captures",
  });

  // When
  await user.press(
    screen.getByRole("button", { name: "Ajouter des captures" }),
  );

  // Then
  expect(launch).toHaveBeenLastCalledWith(
    expect.objectContaining({
      allowsMultipleSelection: true,
      selectionLimit: 4,
    }),
  );

  // When
  await user.press(
    screen.getByRole("button", { name: "Changer l’image : Logo du club" }),
  );

  // Then
  expect(launch).toHaveBeenLastCalledWith(
    expect.objectContaining({
      allowsMultipleSelection: false,
    }),
  );
});

it.each(["Ajouter des captures", "Changer l’image : Image 2"])(
  "shows progress only on %s and blocks all other attachment actions",
  async (name) => {
    // Given
    const picker = Promise.withResolvers<ImagePicker.ImagePickerResult>();
    launch.mockReturnValue(picker.promise);
    const user = userEvent.setup();
    await renderField({
      images: [logo, { ...logo, id: "second", label: "Image 2" }],
      multiple: true,
      chooseLabel: "Ajouter des captures",
      onSelect: jest.fn(),
      onRemove: jest.fn(),
    });

    // When
    await user.press(screen.getByRole("button", { name }));

    // Then
    expect(screen.getByRole("button", { busy: true })).toHaveAccessibleName(
      name,
    );
    expect(screen.queryByRole("button", { disabled: false })).toBeNull();
    expect(modalVisibility).toHaveBeenLastCalledWith(true);

    // When
    await act(async () => picker.resolve({ canceled: true, assets: null }));

    // Then
    expect(modalVisibility).toHaveBeenLastCalledWith(false);
    expect(screen.queryByRole("button", { busy: true })).toBeNull();
    expect(screen.getByRole("button", { name })).toBeEnabled();
  },
);

it("keeps a failed attachment thumbnail in its nominal slot with its file actions", async () => {
  // Given: the field retains its caller-owned attachment and native selection actions.
  const onSelect = jest.fn();
  const onRemove = jest.fn();
  const view = await renderField({ images: [logo], onSelect, onRemove });
  // When: the native bitmap decoder fails independently of the caller-owned file.
  await fireEvent(
    screen.getByRole("image", { name: "Miniature : Logo du club" }),
    "error",
    { nativeEvent: { error: "Controlled native decode failure" } },
  );

  // Then
  expect(
    screen.getByRole("image", { name: "Image indisponible : Logo du club" }),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("button", { name: "Changer l’image : Logo du club" }),
  ).toBeEnabled();
  expect(
    screen.getByRole("button", { name: "Supprimer l’image : Logo du club" }),
  ).toBeEnabled();
  expect(screen.queryByRole("alert")).not.toBeOnTheScreen();
  expect(screen.queryByRole("button", { name: "Réessayer" })).toBeNull();
  expect(onSelect).not.toHaveBeenCalled();
  expect(onRemove).not.toHaveBeenCalled();
  expect(mockDeleteFile).not.toHaveBeenCalled();

  // When: the owner accepts another URI for the same attachment.
  await view.rerender(
    <MediaProviders>
      <ImageField
        images={[{ ...logo, uri: "file:///replacement.png" }]}
        onSelect={onSelect}
        onRemove={onRemove}
      />
    </MediaProviders>,
  );

  // Then: only the former native failure is discarded.
  expect(
    screen.queryByRole("image", { name: "Image indisponible : Logo du club" }),
  ).not.toBeOnTheScreen();
  expect(
    screen.getByRole("image", { name: "Miniature : Logo du club" }),
  ).toBeOnTheScreen();
});

it("blocks reselection during owner preparation and recovers safely from rejection", async () => {
  // Given
  launch.mockResolvedValue({ canceled: false, assets: [photo] });
  const preparation = Promise.withResolvers<void>();
  const onSelect = jest.fn(() => preparation.promise);
  const onRemove = jest.fn();
  const user = userEvent.setup();
  await renderField({ images: [logo], onSelect, onRemove });

  // When
  await user.press(
    screen.getByRole("button", { name: "Changer l’image : Logo du club" }),
  );

  // Then
  expect(modalVisibility).toHaveBeenLastCalledWith(false);
  expect(
    screen.getByRole("button", {
      name: "Changer l’image : Logo du club",
      busy: true,
      disabled: true,
    }),
  ).toBeOnTheScreen();
  expect(
    screen.getByRole("button", {
      name: "Supprimer l’image : Logo du club",
      disabled: true,
    }),
  ).toBeOnTheScreen();

  // When
  await user.press(
    screen.getByRole("button", {
      name: "Changer l’image : Logo du club",
      disabled: true,
    }),
  );

  // Then
  expect(launch).toHaveBeenCalledTimes(1);
  expect(onSelect).toHaveBeenCalledTimes(1);
  expect(mockDeleteFile).not.toHaveBeenCalled();

  // When
  await act(async () => {
    preparation.reject(new Error("private URI"));
  });

  // Then
  expect(await screen.findByRole("alert")).toHaveTextContent(TECHNICAL_ERROR);
  expect(mockDeleteFile).toHaveBeenCalledWith(photo.uri);
  expect(
    screen.getByRole("button", {
      name: "Changer l’image : Logo du club",
      disabled: false,
    }),
  ).toBeOnTheScreen();
});

it("prevents all image actions when the caller disables the field", async () => {
  // Given
  const user = userEvent.setup();
  const onRemove = jest.fn();
  await renderField({
    onSelect: jest.fn(),
    onRemove,
    images: [logo],
    disabled: true,
  });

  // When
  await user.press(
    screen.getByRole("button", {
      name: "Changer l’image : Logo du club",
      disabled: true,
    }),
  );
  await user.press(
    screen.getByRole("button", {
      name: "Supprimer l’image : Logo du club",
      disabled: true,
    }),
  );

  // Then
  expect(launch).not.toHaveBeenCalled();
  expect(onRemove).not.toHaveBeenCalled();
});

it("ignores a native selection returned after the field unmounts", async () => {
  // Given
  const picker = Promise.withResolvers<ImagePicker.ImagePickerResult>();
  launch.mockReturnValue(picker.promise);
  const user = userEvent.setup();
  const onSelect = jest.fn();
  await renderField({ onSelect });

  // When
  await user.press(screen.getByRole("button", { name: "Choisir une image" }));
  await screen.unmount();
  await act(async () => {
    picker.resolve({ canceled: false, assets: [photo] });
  });

  // Then
  expect(onSelect).not.toHaveBeenCalled();
  expect(mockDeleteFile).toHaveBeenCalledWith(photo.uri);
});

it("retains the caller's image choice after an empty-field validation error", async () => {
  // Given
  launch.mockResolvedValue({ canceled: false, assets: [photo] });
  const user = userEvent.setup();
  const onSelect = jest.fn();
  await renderField({
    onSelect,
    error: "Cette capture ne peut pas être utilisée.",
    chooseLabel: "Choisir une autre capture",
  });

  // When
  await user.press(
    screen.getByRole("button", { name: "Choisir une autre capture" }),
  );

  // Then
  expect(onSelect).toHaveBeenCalledWith([photo], undefined);
  expect(screen.getByRole("alert")).toHaveTextContent(
    "Cette capture ne peut pas être utilisée.",
  );
});

it.each([
  "content://media/external/images/37",
  "ph://original-library-asset",
  "file:///library/original.jpg",
  "file:///cache-neighbor/original.jpg",
  "file:///cache/../library/original.jpg",
  "file:///cache/%2e%2e/library/original.jpg",
  "file:///cache/nested%2f..%2f../library/original.jpg",
  "file://another-host/cache/original.jpg",
  "file:///cache",
  "not a local URI",
])("preserves a borrowed or non-cache picker source: %s", async (uri) => {
  // Given
  const borrowed = { ...photo, uri };
  launch.mockResolvedValue({ canceled: false, assets: [borrowed] });
  const user = userEvent.setup();
  const onSelect = jest.fn();
  await renderField({ onSelect });

  // When
  await user.press(screen.getByRole("button", { name: "Choisir une image" }));

  // Then
  expect(onSelect).toHaveBeenCalledWith([borrowed], undefined);
  expect(mockDeleteFile).not.toHaveBeenCalled();
});

it("releases every delivered cache copy after preparation settles even if the field unmounted", async () => {
  // Given
  const second = {
    ...photo,
    uri: "file:///cache/ImagePicker/second.jpg",
    assetId: "file:///library/original.jpg",
  };
  launch.mockResolvedValue({ canceled: false, assets: [photo, second] });
  const preparation = Promise.withResolvers<void>();
  const onSelect = jest.fn(() => preparation.promise);
  const user = userEvent.setup();
  await renderField({
    onSelect,
    multiple: true,
    selectionLimit: 2,
  });
  await user.press(screen.getByRole("button", { name: "Choisir une image" }));
  expect(onSelect).toHaveBeenCalledWith([photo, second], undefined);

  // When
  await screen.unmount();

  // Then
  expect(mockDeleteFile).not.toHaveBeenCalled();

  // When
  await act(async () => preparation.resolve());

  // Then
  expect(mockDeleteFile).toHaveBeenCalledTimes(2);
  expect(mockDeleteFile).toHaveBeenCalledWith(photo.uri);
  expect(mockDeleteFile).toHaveBeenCalledWith(second.uri);
});

/** Matches the application's theme and transient feedback owners for native selection scenarios. */
function MediaProviders({ children }: Readonly<PropsWithChildren>) {
  return (
    <ThemeProvider>
      <ActionFeedbackProvider scopeKey="image-selection-test">
        <ContentModalVisibility value={modalVisibility}>
          {children}
        </ContentModalVisibility>
      </ActionFeedbackProvider>
    </ThemeProvider>
  );
}
