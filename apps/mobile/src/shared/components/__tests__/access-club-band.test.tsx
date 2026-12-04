import { fireEvent, render, screen } from "@testing-library/react-native";
import { Image } from "expo-image";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { AccessClubBand } from "../access-club-band";
import { accessClubLogos } from "../access-club-logos";

jest.mock("expo-image", () => ({ Image: jest.fn(() => null) }));

it("renders every bundled club logo while keeping the band out of the accessibility tree", async () => {
  // Given
  await render(
    <ThemeProvider>
      <AccessClubBand />
    </ThemeProvider>,
  );

  // When
  await fireEvent(
    screen.getByTestId("access-club-band", { includeHiddenElements: true }),
    "layout",
    { nativeEvent: { layout: { width: 390 } } },
  );

  // Then
  const sources = new Set(
    jest.mocked(Image).mock.calls.map(([props]) => props.source),
  );
  expect(sources.size).toBe(36);
  expect(sources).toEqual(new Set(accessClubLogos));
  expect(screen.queryByTestId("access-club-band")).toBeNull();
});
