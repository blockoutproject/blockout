import type { SupportContextRequest } from "../../../../.generated/schemas/index.zod";
import { supportScreens } from "../model/support-context";
import type { SupportValues } from "../schemas/support-schema";

/** Supplies an editable context-based classification and known contact without asserting ownership. */
export function supportValues(
  context: SupportContextRequest = {},
  replyEmail = "",
): SupportValues {
  let subject: SupportValues["subject"] = "";
  if (
    context.screen === supportScreens.contribution ||
    context.screen === supportScreens["stream-links"]
  ) {
    subject = "stream-links";
  } else if (context.target) {
    subject = "sporting-data";
  } else if (context.screen === supportScreens["sign-in"]) {
    subject = "account";
  }
  return {
    images: [],
    kind: "problem",
    subject,
    title: "",
    description: "",
    replyEmail,
  };
}
