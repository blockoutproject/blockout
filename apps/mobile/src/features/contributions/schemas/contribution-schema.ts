import { z } from "zod";
import type { StreamPlatformEnum } from "../../../../.generated/schemas/index.zod";
import { safeWebsite } from "@/shared/native/safe-website";

/** Recognizes provider hosts locally without asserting that the address contains an available live stream. */
export function streamPlatform(
  hostname: string,
): StreamPlatformEnum | undefined {
  const host = hostname.toLowerCase();
  const matches = (domain: string) =>
    host === domain || host.endsWith(`.${domain}`);
  if (host === "youtu.be" || matches("youtube.com")) {
    return "youtube";
  }
  if (host === "fb.watch" || matches("facebook.com")) {
    return "facebook";
  }
  if (matches("twitch.tv")) {
    return "twitch";
  }
}

/** Editing validation only; the backend rechecks current rights, sporting facts and literal address policy. */
export const contributionSchema = z.object({
  url: z
    .string()
    .refine(
      (value) =>
        !!safeWebsite(value) && !!streamPlatform(new URL(value).hostname),
      "Utilisez une adresse HTTP(S) YouTube, Twitch ou Facebook sans identifiants.",
    ),
});

/** Local address draft, independent of revision and private owner projections. */
export type ContributionValues = z.infer<typeof contributionSchema>;
