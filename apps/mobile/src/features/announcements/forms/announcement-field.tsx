import { Controller, type UseFormReturn } from "react-hook-form";
import { TextField, type TextFieldProps } from "@/shared/components/text-field";
import type { AnnouncementValues } from "./announcement-values";
import { formatInputDate } from "../calendar";

type FieldName =
  | "title"
  | "text"
  | "sponsorName"
  | "url"
  | "actionLabel"
  | "startDate"
  | "endDate"
  | `images.${number}.${"title" | "text"}`;

export function AnnouncementField({
  form,
  name,
  ...props
}: Readonly<
  TextFieldProps & { form: UseFormReturn<AnnouncementValues>; name: FieldName }
>) {
  const isDate = name === "startDate" || name === "endDate";
  return (
    <Controller
      control={form.control}
      name={name}
      render={({ field, fieldState }) => (
        <TextField
          {...props}
          ref={field.ref}
          value={field.value ?? ""}
          onChangeText={(value) => {
            if (isDate) {
              form.clearErrors("root.schedule");
            }
            field.onChange(isDate ? formatInputDate(value) : value);
          }}
          onBlur={field.onBlur}
          error={fieldState.error?.message}
        />
      )}
    />
  );
}
