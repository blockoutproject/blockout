import {
  cleanup,
  render,
  screen,
  userEvent,
} from "@testing-library/react-native";
import { useForm } from "react-hook-form";
import { Keyboard } from "react-native";
import { ActionFeedbackProvider } from "@/shared/components/action-feedback";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import {
  files,
  picker,
  pickedImage,
  renderedImage,
  resetNativeImages,
} from "@/features/support/test-support/native-images";
import {
  AnnouncementImages,
  useAnnouncementImages,
} from "../forms/announcement-images";
import type { AnnouncementValues } from "../forms/announcement-values";

jest.mock("@sentry/react-native", () => ({ captureException: jest.fn() }));
jest.mock("expo-image-picker", () => ({
  ...jest.requireActual("expo-image-picker"),
  ...jest.requireActual("@/features/support/test-support/native-images").picker,
}));
jest.mock(
  "expo-image-manipulator",
  () =>
    jest.requireActual("@/features/support/test-support/native-images")
      .manipulator,
);
jest.mock(
  "expo-file-system",
  () =>
    jest.requireActual("@/features/support/test-support/native-images")
      .nativeFileSystem,
);
jest.mock("../components/announcement-card", () => ({
  AnnouncementMedia: () => null,
}));

beforeEach(resetNativeImages);
afterEach(cleanup);
afterEach(() => {
  jest.restoreAllMocks();
});

async function edit() {
  let values!: () => AnnouncementValues;
  let retainUntil!: (attempt: Promise<unknown>) => void;

  function Editor() {
    const form = useForm<AnnouncementValues>({
      defaultValues: {
        wordingMode: "shared",
        title: "Stage",
        text: "Commun",
        images: [{ id: "cover", url: "/cover", width: 800, height: 800 }],
      },
    });
    const images = useAnnouncementImages(form, () => true);
    values = form.getValues;
    retainUntil = images.retainUntil;
    return (
      <AnnouncementImages
        form={form}
        images={images}
        disabled={images.pending}
      />
    );
  }

  await render(
    <ThemeProvider>
      <ActionFeedbackProvider scopeKey="editor">
        <Editor />
      </ActionFeedbackProvider>
    </ThemeProvider>,
  );
  return { values, retainUntil };
}

it("moves individual wording with the selected image, including a return to a single image", async () => {
  // Given the editor already has a square cover and shared wording.
  const user = userEvent.setup();
  const { values } = await edit();
  picker.launchImageLibraryAsync.mockResolvedValueOnce({
    canceled: false,
    assets: [pickedImage()],
  });
  renderedImage.saveAsync.mockResolvedValueOnce({
    uri: "file:///cache/new.jpg",
    width: 1600,
    height: 900,
  });
  await user.press(screen.getByRole("button", { name: "Ajouter des images" }));
  expect(screen.getByText(/1:1/)).toBeOnTheScreen();
  const mode = screen.getByRole("checkbox", { name: "Un texte par image" });
  expect(mode).not.toBeChecked();
  await user.press(mode);
  expect(mode).toBeChecked();
  await user.type(
    screen.getAllByLabelText("Sous-texte (facultatif)")[1],
    " du soir",
  );
  await user.type(screen.getAllByLabelText("Titre")[0], " A", {
    skipBlur: true,
  });
  const dismiss = jest.spyOn(Keyboard, "dismiss");

  // When
  await user.press(screen.getByRole("button", { name: "Descendre l’image 1" }));

  // Then the displayed fields and the draft agree on which image moved.
  expect(dismiss).toHaveBeenCalled();
  expect(screen.getByText(/16:9/)).toBeOnTheScreen();
  expect(screen.getAllByLabelText("Titre")[1]).toHaveDisplayValue("Stage A");
  expect(
    screen.getAllByLabelText("Sous-texte (facultatif)")[0],
  ).toHaveDisplayValue("Commun du soir");
  expect(values().images).toMatchObject([
    {
      title: "Stage",
      text: "Commun du soir",
      file: { uri: "file:///cache/new.jpg" },
    },
    { id: "cover", title: "Stage A", text: "Commun" },
  ]);
  await user.press(mode);
  expect(mode).not.toBeChecked();
  expect(screen.getByLabelText("Sous-texte (facultatif)")).toHaveDisplayValue(
    "Commun",
  );
  await user.press(mode);
  await user.type(screen.getAllByLabelText("Titre")[0], " B", {
    skipBlur: true,
  });
  dismiss.mockClear();
  await user.press(screen.getByRole("button", { name: "Retirer l’image 2" }));
  expect(dismiss).toHaveBeenCalled();
  expect(
    screen.queryByRole("checkbox", { name: "Un texte par image" }),
  ).toBeNull();
  expect(screen.getByLabelText("Titre")).toHaveDisplayValue("Stage B");
  expect(screen.getByLabelText("Sous-texte (facultatif)")).toHaveDisplayValue(
    "Commun du soir",
  );
  expect(screen.queryByText(/première image/)).toBeNull();
  await user.press(screen.getByRole("button", { name: "Retirer l’image 1" }));
  expect(files.get("file:///cache/new.jpg")?.exists).toBe(false);
});

it("rejects a failed batch, caps mixed selections at five and releases files when the last upload settles", async () => {
  // Given the second image cannot be prepared.
  const user = userEvent.setup();
  const { values, retainUntil } = await edit();
  const add = screen.getByRole("button", { name: "Ajouter des images" });
  picker.launchImageLibraryAsync.mockResolvedValueOnce({
    canceled: false,
    assets: [pickedImage(), pickedImage(2)],
  });
  renderedImage.saveAsync
    .mockResolvedValueOnce({
      uri: "file:///cache/first.jpg",
      width: 800,
      height: 600,
    })
    .mockRejectedValueOnce(new Error("Unreadable"));
  await user.press(add);
  expect(
    await screen.findByRole("alert", {
      name: /Impossible d’ajouter ces images/,
    }),
  ).toBeVisible();
  expect(values().images).toEqual([expect.objectContaining({ id: "cover" })]);
  expect(files.get("file:///cache/first.jpg")?.exists).toBe(false);

  // When the operator fills the four remaining slots and leaves during upload.
  picker.launchImageLibraryAsync.mockResolvedValueOnce({
    canceled: false,
    assets: Array.from({ length: 4 }, (_, i) => pickedImage(i)),
  });
  await user.press(add);
  expect(picker.launchImageLibraryAsync).toHaveBeenLastCalledWith(
    expect.objectContaining({
      allowsMultipleSelection: true,
      selectionLimit: 4,
    }),
  );
  expect(screen.queryByRole("alert")).toBeNull();
  expect(values().images).toHaveLength(5);
  expect(add).toBeDisabled();
  await user.press(add);
  expect(picker.launchImageLibraryAsync).toHaveBeenCalledTimes(2);
  expect(
    screen.getAllByRole("button", { name: /Retirer l’image/ }),
  ).toHaveLength(5);
  const file = values().images[1].file;
  const upload = Promise.withResolvers<void>();
  retainUntil(upload.promise);
  const other = values().images[2].file;
  await user.press(screen.getByRole("button", { name: "Retirer l’image 2" }));
  await cleanup();

  // Then even a queued removal keeps the submitted bytes until the request settles.
  expect(file?.exists).toBe(true);
  expect(other?.exists).toBe(true);
  upload.reject(new Error("Upload failed"));
  await expect(upload.promise).rejects.toThrow("Upload failed");
  expect(file?.exists).toBe(false);
  expect(other?.exists).toBe(false);
});
