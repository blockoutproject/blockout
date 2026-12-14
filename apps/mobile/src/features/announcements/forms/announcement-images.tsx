import { randomUUID } from "expo-crypto";
import type { File } from "expo-file-system";
import {
  ArrowDown,
  ArrowUp,
  Square,
  SquareCheck,
  Trash2,
} from "lucide-react-native";
import { useEffect, useRef, useState } from "react";
import { useFieldArray, useWatch, type UseFormReturn } from "react-hook-form";
import { Keyboard, StyleSheet, Text, View } from "react-native";
import { announcementMessageRequestImagesMax as imageLimit } from "../../../../.generated/schemas/index.zod";
import { EntryRow } from "@/shared/components/entry-row";
import { IconButton } from "@/shared/components/icon-button";
import { ImageField } from "@/shared/components/image-field";
import { Surface } from "@/shared/components/surface";
import { deleteOwnedImage } from "@/shared/images/delete-owned-image";
import { prepareImage } from "@/shared/images/prepare-image";
import { useImageSelection } from "@/shared/images/use-image-selection";
import { useTheme } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { AnnouncementMedia } from "../components/announcement-card";
import { AnnouncementField } from "./announcement-field";
import type {
  AnnouncementImage,
  AnnouncementValues,
} from "./announcement-values";

type Editor = UseFormReturn<AnnouncementValues>;

/** Retained images remain server references. Only prepared files belong to this editor and its last send. */
export function useAnnouncementImages(form: Editor, canSelect: () => boolean) {
  const { control, getValues } = form;
  const { fields, append, move, remove } = useFieldArray({
    control,
    name: "images",
    keyName: "key",
  });
  const active = useRef(false);
  const files = useRef(new Set<File>());
  const upload = useRef<Promise<unknown> | undefined>(undefined);
  const [error, setError] = useState<string>();

  useEffect(() => {
    active.current = true;
    const owned = files.current;

    function release() {
      owned.forEach(deleteOwnedImage);
      owned.clear();
    }

    return () => {
      active.current = false;
      if (upload.current) {
        void upload.current.then(release, release);
      } else {
        release();
      }
    };
  }, []);

  const selection = useImageSelection({
    mode: "multiple",
    canSelect,
    selectionLimit: imageLimit - fields.length,
    async onSelect(assets) {
      if (getValues("images").length + assets.length > imageLimit) {
        setError("Vous pouvez ajouter cinq images maximum.");
        return;
      }
      const added: (AnnouncementImage & { file: File })[] = [];
      try {
        for (const asset of assets) {
          const id = randomUUID();
          const prepared = await prepareImage(asset);
          added.push({ ...prepared, id, url: prepared.file.uri });
          if (!active.current) {
            break;
          }
        }
      } catch {
        if (active.current) {
          setError(
            "Impossible d’ajouter ces images. Choisissez des images PNG ou JPEG de 5 Mio maximum chacune.",
          );
        }
      }
      if (!active.current || added.length !== assets.length) {
        added.forEach(({ file }) => deleteOwnedImage(file));
        return;
      }
      setError(undefined);
      added.forEach(({ file }) => files.current.add(file));
      append(added, { shouldFocus: false });
    },
  });

  return {
    ...selection,
    fields,
    error,
    move,
    remove(index: number) {
      const file = fields[index].file;
      if (file) {
        files.current.delete(file);
        deleteOwnedImage(file);
      }
      setError(undefined);
      remove(index);
    },
    retainUntil(attempt: Promise<unknown>) {
      upload.current = attempt;
    },
  };
}

function frameRatio({ width, height }: AnnouncementImage) {
  const ratio = width / height;
  for (const [w, h] of [
    [1, 1],
    [4, 5],
    [9, 16],
    [16, 9],
    [3, 4],
    [4, 3],
    [2, 3],
    [3, 2],
    [5, 4],
  ]) {
    if (Math.abs(ratio / (w / h) - 1) < 0.002) {
      return w + ":" + h;
    }
  }
  return ratio.toLocaleString("fr-FR", { maximumFractionDigits: 2 }) + ":1";
}

function CopyFields({
  form,
  index,
  disabled,
}: {
  form: Editor;
  index?: number;
  disabled: boolean;
}) {
  return (
    <>
      <AnnouncementField
        form={form}
        name={index === undefined ? "title" : `images.${index}.title`}
        label="Titre"
        editable={!disabled}
      />
      <AnnouncementField
        form={form}
        name={index === undefined ? "text" : `images.${index}.text`}
        label="Sous-texte (facultatif)"
        multiline
        editable={!disabled}
      />
    </>
  );
}

/** The two wording modes seed each other only while empty. An individual caption follows its image. */
export function AnnouncementImages({
  form,
  images,
  disabled,
}: Readonly<{
  form: Editor;
  images: ReturnType<typeof useAnnouncementImages>;
  disabled: boolean;
}>) {
  const { colors } = useTheme();
  const { getValues, setValue, control } = form;
  const individual = useWatch({ control, name: "wordingMode" }) === "per-image";
  const { fields } = images;
  const multiple = fields.length > 1;
  const busy = disabled || images.pending;
  const Checkbox = individual ? SquareCheck : Square;

  function share({ title, text }: AnnouncementImage) {
    setValue("title", title ?? "", { shouldDirty: true });
    setValue("text", text ?? "", { shouldDirty: true });
  }

  function toggle() {
    const { images, title, text } = getValues();
    if (!individual && images.every((image) => !image.title && !image.text)) {
      images.forEach((_, i) => {
        setValue(`images.${i}.title`, title, { shouldDirty: true });
        setValue(`images.${i}.text`, text, { shouldDirty: true });
      });
    } else if (individual && !title && !text) {
      share(images[0]);
    }
    setValue("wordingMode", individual ? "shared" : "per-image", {
      shouldDirty: true,
    });
  }

  function move(from: number, to: number) {
    Keyboard.dismiss();
    images.move(from, to);
  }

  function remove(index: number) {
    Keyboard.dismiss();
    if (individual && fields.length === 2) {
      share(getValues("images")[1 - index]);
      setValue("wordingMode", "shared", { shouldDirty: true });
    }
    images.remove(index);
  }

  return (
    <Surface style={styles.form}>
      <Text
        accessibilityRole="header"
        style={[tokens.typography.headingSm, { color: colors.text }]}
      >
        Message
      </Text>
      {multiple && (
        <EntryRow
          label="Un texte par image"
          accessibilityRole="checkbox"
          accessibilityState={{ checked: individual }}
          icon={
            <Checkbox
              accessible={false}
              color={colors.icon}
              size={tokens.size.icon.md}
            />
          }
          disabled={busy}
          onPress={toggle}
          style={styles.mode}
        />
      )}
      {!individual && <CopyFields form={form} disabled={busy} />}
      {multiple && (
        <Text
          accessibilityLiveRegion="polite"
          style={[tokens.typography.metadata, { color: colors.secondaryText }]}
        >
          La première image fixe le cadre du carrousel.{" "}
          <Text style={{ color: colors.text }}>{frameRatio(fields[0])}</Text>
        </Text>
      )}
      {fields.map((image, index) => (
        <View
          key={image.key}
          style={[styles.image, { borderColor: colors.border }]}
        >
          <View style={styles.row}>
            <AnnouncementMedia image={image} style={styles.thumb} />
            <Text
              accessibilityLabel={`Image ${index + 1}`}
              style={[styles.number, { color: colors.text }]}
            >
              {index + 1}
            </Text>
            {multiple && (
              <>
                <IconButton
                  label={`Monter l’image ${index + 1}`}
                  onPress={() => move(index, index - 1)}
                  disabled={busy || index === 0}
                >
                  <ArrowUp size={tokens.size.icon.md} color={colors.icon} />
                </IconButton>
                <IconButton
                  label={`Descendre l’image ${index + 1}`}
                  onPress={() => move(index, index + 1)}
                  disabled={busy || index === fields.length - 1}
                >
                  <ArrowDown size={tokens.size.icon.md} color={colors.icon} />
                </IconButton>
              </>
            )}
            <IconButton
              label={`Retirer l’image ${index + 1}`}
              onPress={() => remove(index)}
              disabled={busy}
            >
              <Trash2 size={tokens.size.icon.md} color={colors.error} />
            </IconButton>
          </View>
          {individual && (
            <CopyFields form={form} index={index} disabled={busy} />
          )}
        </View>
      ))}
      <ImageField
        images={[]}
        selection={images}
        multiple
        size="compact"
        chooseLabel="Ajouter des images"
        error={images.error}
        disabled={disabled || fields.length >= imageLimit}
      />
    </Surface>
  );
}

const styles = StyleSheet.create({
  form: { gap: tokens.layout.form.gap },
  mode: { paddingHorizontal: 0, marginVertical: -tokens.spacing.sm },
  image: {
    borderTopWidth: tokens.border.thin,
    paddingTop: tokens.spacing.md,
    gap: tokens.layout.form.gap,
  },
  row: { flexDirection: "row", alignItems: "center" },
  thumb: {
    width: 76,
    minWidth: tokens.size.media.entity,
    flexShrink: 1,
    height: 54,
    borderRadius: tokens.media.radius.preview,
    overflow: "hidden",
  },
  number: {
    ...tokens.typography.strong,
    marginLeft: tokens.spacing.compact,
    marginRight: "auto",
  },
});
