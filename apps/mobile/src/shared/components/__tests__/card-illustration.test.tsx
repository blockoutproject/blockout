import { act, render } from "@testing-library/react-native";
import { Image } from "expo-image";
import { AccessibilityInfo } from "react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { CardIllustration } from "../card-illustration";

jest.mock("expo-image", () => ({ Image: jest.fn(() => null) }));

afterEach(() => {
  jest.restoreAllMocks();
  jest.mocked(Image).mockClear();
});

it("pauses the configured image after a live motion preference change", async () => {
  // Given
  jest
    .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
    .mockResolvedValue(false);
  const subscribe = jest.spyOn(AccessibilityInfo, "addEventListener");
  const uri = "https://assets.example.invalid/maintenance.gif";
  await render(
    <ThemeProvider>
      <CardIllustration uri={uri} onError={jest.fn()} />
    </ThemeProvider>,
  );

  expect(jest.mocked(Image).mock.lastCall?.[0]).toMatchObject({
    source: { uri },
    cachePolicy: "memory",
    autoplay: true,
  });

  // When
  const listener = subscribe.mock.calls.find(
    ([event]) => event === "reduceMotionChanged",
  )?.[1];
  expect(listener).toBeDefined();
  await act(() => listener?.(true));

  // Then
  expect(jest.mocked(Image).mock.lastCall?.[0]).toMatchObject({
    source: { uri },
    autoplay: false,
  });
});
