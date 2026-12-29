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

async function edit(canEdit = () => true) {
  let values!: () => AnnouncementValues;
  let retainUntil!: (attempt: Promise<void>) => Promise<void>;

  function Editor() {
    const form = useForm<AnnouncementValues>({
      defaultValues: {
        wordingMode: "shared",
        title: "Stage",
        text: "Commun",
        images: [{ id: "cover", url: "/cover", width: 800, height: 800 }],
      },
    });
    const images = useAnnouncementImages(form, canEdit);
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

it("keeps image order and individual wording when edits race a save", async () => {
  // Given
  const user = userEvent.setup();
  let saving = false;
  const { values } = await edit(() => !saving);
  picker.launchImageLibraryAsync.mockResolvedValueOnce({
    canceled: false,
    assets: [pickedImage()],
  });
  await user.press(screen.getByRole("button", { name: "Ajouter des images" }));
  const mode = screen.getByRole("checkbox", { name: "Un texte par image" });
  await user.press(mode);

  // When
  saving = true;
  await user.press(screen.getByRole("button", { name: "Retirer l’image 1" }));
  expect(mode).toBeChecked();
  await user.press(screen.getByRole("button", { name: "Descendre l’image 1" }));
  await user.press(mode);

  // Then
  expect(values().wordingMode).toBe("per-image");
  expect(values().images).toHaveLength(2);
  expect(values().images[0].id).toBe("cover");
});

it("rejects a failed batch and caps mixed selections at five", async () => {
  // Given the second image cannot be prepared.
  const user = userEvent.setup();
  const { values } = await edit();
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

  // When the operator fills the four remaining slots.
  picker.launchImageLibraryAsync.mockResolvedValueOnce({
    canceled: false,
    assets: Array.from({ length: 4 }, (_, i) => pickedImage(i)),
  });
  await user.press(add);

  // Then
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
});

it.each(["success", "failure"])(
  "releases each prepared file once after upload %s, even when the editor closes",
  async (outcome) => {
    // Given
    const { values, retainUntil } = await edit();
    picker.launchImageLibraryAsync.mockResolvedValueOnce({
      canceled: false,
      assets: [pickedImage(), pickedImage(2)],
    });
    await userEvent.press(
      screen.getByRole("button", { name: "Ajouter des images" }),
    );
    const prepared = values()
      .images.slice(1)
      .map(({ url }) => files.get(url));
    expect(prepared).toHaveLength(2);
    const upload = Promise.withResolvers<void>();
    const sending = retainUntil(upload.promise);

    // When
    await cleanup();

    // Then
    for (const file of prepared) {
      expect(file?.exists).toBe(true);
    }
    if (outcome === "success") {
      upload.resolve();
      await sending;
    } else {
      upload.reject(new Error("Lost response"));
      await expect(sending).rejects.toThrow("Lost response");
    }
    for (const file of prepared) {
      expect(file?.delete).toHaveBeenCalledTimes(1);
    }
  },
);
