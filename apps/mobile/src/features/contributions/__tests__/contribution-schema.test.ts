import {
  contributionSchema,
  streamPlatform,
} from "../schemas/contribution-schema";

it.each([
  ["http://YouTube.com/a?x=1#t", "youtube"],
  ["https://sub.twitch.tv/channel", "twitch"],
  ["https://youtu.be/id", "youtube"],
  ["https://fb.watch/id", "facebook"],
  ["https://www.facebook.com/page", "facebook"],
])("preserves an authorized literal address: %s", (url, platform) => {
  // Given
  const draft = { url };

  // When
  const parsed = contributionSchema.parse(draft);

  // Then
  expect(parsed.url).toBe(url);
  expect(streamPlatform(new URL(parsed.url).hostname)).toBe(platform);
});
it.each([
  "",
  "youtube.com/video",
  "https://youtube.com.evil.invalid/video",
  "https://evil-youtube.com",
  "https://person:secret@youtube.com/video",
  "https://sub.youtu.be/id",
  "ftp://twitch.tv/channel",
  "not a URI",
])("refuses unsupported local input: %s", (url) => {
  // Given
  const draft = { url };

  // When
  const parsed = contributionSchema.safeParse(draft);

  // Then
  expect(parsed.success).toBe(false);
});
