import { actionSurface, contextualActionPaint } from "../control-styles";

it("keeps a neutral fill solid when both stops match it", () => {
  // Given
  const white = "#F7F7F8";

  // When
  const surface = actionSurface(white, [white, white]);

  // Then
  expect(surface).toEqual({ backgroundColor: white });
});

it.each([
  {
    description: "the generated stop is darker than the ink can cover",
    primary: "#777777",
    stops: undefined,
  },
  {
    description: "the authored gradient loses contrast between readable stops",
    primary: "#0080C0",
    stops: ["#0080C0", "#A060A0", "#A060A0"],
  },
])(
  "falls back to the division primary when $description",
  ({ primary, stops }) => {
    // When
    const paint = contextualActionPaint(primary, stops);

    // Then
    expect(paint).toEqual({
      foreground: "#000000",
      surface: { backgroundColor: primary },
    });
  },
);

it("preserves authored stops when the primary ink remains readable", () => {
  // Given
  const primary = "#9C1A7D";
  const stops = [primary, "#80166F", "#600E59"];

  // When
  const paint = contextualActionPaint(primary, stops);

  // Then
  expect(paint).toEqual({
    foreground: "#FFFFFF",
    surface: {
      backgroundColor: primary,
      backgroundImage: "linear-gradient(120deg, #9C1A7D, #80166F, #600E59)",
    },
  });
});
