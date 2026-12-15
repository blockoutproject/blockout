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
  const user = userEvent.setup();
  return {
    values,
    retainUntil,
    user,
    press: (name: string) => user.press(screen.getByLabelText(name)),
  };
}

it("moves individual wording with the selected image, including a return to a single image", async () => {
  const { values, user, press } = await edit();
  picker.launchImageLibraryAsync.mockResolvedValueOnce({
    canceled: false,
    assets: [pickedImage()],
  });
  renderedImage.saveAsync.mockResolvedValueOnce({
    uri: "file:///cache/new.jpg",
    width: 1600,
    height: 900,
  });
  await press("Ajouter des images");
  expect(screen.getByText(/1:1/)).toBeOnTheScreen();
  await press("Un texte par image");
  await user.type(
    screen.getAllByLabelText("Sous-texte (facultatif)")[1],
    " du soir",
  );
  await user.type(screen.getAllByLabelText("Titre")[0], " A", {
    skipBlur: true,
  });
  const dismiss = jest.spyOn(Keyboard, "dismiss");
  await press("Descendre l’image 1");
  expect(dismiss).toHaveBeenCalled();
  expect(screen.getByText(/16:9/)).toBeOnTheScreen();
  expect(values().images).toMatchObject([
    {
      title: "Stage",
      text: "Commun du soir",
      file: { uri: "file:///cache/new.jpg" },
    },
    { id: "cover", title: "Stage A", text: "Commun" },
  ]);
  await press("Un texte par image");
  expect(screen.getByLabelText("Sous-texte (facultatif)")).toHaveDisplayValue(
    "Commun",
  );
  await press("Un texte par image");
  await user.type(screen.getAllByLabelText("Titre")[0], " B", {
    skipBlur: true,
  });
  dismiss.mockClear();
  await press("Retirer l’image 2");
  expect(dismiss).toHaveBeenCalled();
  expect(screen.getByLabelText("Titre")).toHaveDisplayValue("Stage B");
  expect(screen.getByLabelText("Sous-texte (facultatif)")).toHaveDisplayValue(
    "Commun du soir",
  );
  expect(screen.queryByText(/première image/)).toBeNull();
  await press("Retirer l’image 1");
  expect(files.get("file:///cache/new.jpg")?.exists).toBe(false);
});

it("rejects a failed batch, caps mixed selections at five and releases files when the last upload settles", async () => {
  const { values, retainUntil, press } = await edit();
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
  await press("Ajouter des images");
  expect(values().images).toHaveLength(1);
  expect(files.get("file:///cache/first.jpg")?.exists).toBe(false);
  picker.launchImageLibraryAsync.mockResolvedValueOnce({
    canceled: false,
    assets: Array.from({ length: 4 }, (_, i) => pickedImage(i)),
  });
  await press("Ajouter des images");
  expect(values().images).toHaveLength(5);
  expect(screen.getByLabelText("Ajouter des images")).toBeDisabled();
  const file = values().images[1].file;
  const upload = Promise.withResolvers<void>();
  retainUntil(upload.promise);
  await cleanup();
  expect(file?.exists).toBe(true);
  upload.resolve();
  await upload.promise;
  expect(file?.exists).toBe(false);
});
