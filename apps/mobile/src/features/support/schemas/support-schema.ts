import { z } from "zod";
import type { SupportImage } from "../model/support-images";
import {
  SupportRequestKindEnum,
  SupportRequestSubjectEnum,
} from "../../../../.generated/schemas/index.zod";

/** Editing validation preserves the explanation and enforces canonical UTF-16 bounds without truncation. */
export const supportSchema = z.object({
  images: z.array(z.custom<SupportImage>()).max(5),
  kind: SupportRequestKindEnum,
  subject: z.union([z.literal(""), SupportRequestSubjectEnum]),
  title: z
    .string()
    .trim()
    .min(1, "Indiquez un titre.")
    .refine((value) => value.length <= 200, "Le titre est trop long."),
  description: z
    .string()
    .refine((value) => value.trim().length > 0, "Décrivez votre demande.")
    .pipe(
      z
        .string()
        .refine(
          (value) => value.length <= 10000,
          "La description est trop longue.",
        ),
    ),
  replyEmail: z
    .string()
    .trim()
    .min(1, "Indiquez une adresse e-mail de réponse.")
    .email("Indiquez une adresse e-mail valide.")
    .refine(
      (value) => value.length <= 254,
      "L’adresse e-mail est trop longue.",
    ),
});

/** The editable optional subject uses an empty control value; transport omission belongs to the request mapper. */
export type SupportValues = z.infer<typeof supportSchema>;
