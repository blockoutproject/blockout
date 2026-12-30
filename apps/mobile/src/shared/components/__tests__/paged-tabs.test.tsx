import {
  layoutNativeTabs,
  mockPagerCommands,
  scrollNativeTabs,
} from "@/shared/native/test-support/tab-view-native";
import { GestureHandlerRootView } from "react-native-gesture-handler";
import { useEffect, useState } from "react";
import {
  AccessibilityInfo,
  Dimensions,
  PixelRatio,
  Platform,
  ScrollView,
  Text,
  TextInput,
} from "react-native";
import {
  fireEvent,
  render,
  screen,
  userEvent,
} from "@testing-library/react-native";
import { ThemeProvider } from "@/shared/theme/theme-provider";
import { tokens } from "@/shared/theme/tokens";
import { PagedTabs } from "../paged-tabs";
import { SearchTabs } from "../search-toolbar";

/** A retained feature draft exposes scene lifetime without observing component internals. */
function Draft() {
  const [value, setValue] = useState("");
  return (
    <TextInput
      accessibilityLabel="Note retenue"
      value={value}
      onChangeText={setValue}
    />
  );
}

function FirstScene({ onRead }: Readonly<{ onRead?: () => void }>) {
  useEffect(() => onRead?.(), [onRead]);
  return <Text>Scène initiale</Text>;
}

/** Feature selection is real React state; only the native pager/animation boundary is controlled. */
function Example({
  initialSelected = "one",
  readFirstScene,
  resetKey,
  removeSecond = false,
}: Readonly<{
  initialSelected?: string;
  readFirstScene?: () => void;
  resetKey?: string;
  removeSecond?: boolean;
}>) {
  const [selected, setSelected] = useState(initialSelected);
  return (
    <GestureHandlerRootView>
      <ThemeProvider>
        <PagedTabs
          selected={removeSecond && selected === "two" ? "three" : selected}
          onSelect={setSelected}
          tabs={[
            {
              id: "one",
              label: "Premier",
              content: <FirstScene onRead={readFirstScene} />,
            },
            ...(removeSecond
              ? []
              : [
                  {
                    id: "two",
                    label: "Deuxième",
                    content: <Draft />,
                    preview: <Text>Aperçu décoratif</Text>,
                    resetKey,
                  },
                ]),
            {
              id: "three",
              label: "Troisième",
              content: <Text>Dernière scène</Text>,
              preview: <Text>Aperçu troisième scène</Text>,
            },
          ]}
        />
      </ThemeProvider>
    </GestureHandlerRootView>
  );
}

afterEach(() => jest.restoreAllMocks());

const sportingIdentity = { label: "Identité de l’équipe", height: 274 };
const sportingHeaderColumn = { label: "Équipe", height: 374 };

it.each([
  { first: sportingIdentity, second: sportingHeaderColumn },
  { first: sportingHeaderColumn, second: sportingIdentity },
])(
  "waits for both sporting layouts before starting the selected scene ($first.label first)",
  async ({ first, second }) => {
    // Given
    const read = jest.fn();
    await render(
      <ThemeProvider>
        <PagedTabs
          selected="upcoming"
          onSelect={jest.fn()}
          header={<Text>{sportingHeaderColumn.label}</Text>}
          collapsibleHeader={<Text>{sportingIdentity.label}</Text>}
          tabs={[
            {
              id: "upcoming",
              label: "À venir",
              content: <FirstScene onRead={read} />,
            },
          ]}
        />
      </ThemeProvider>,
    );
    expect(screen.getByRole("tab", { name: "À venir" })).toBeOnTheScreen();

    // When one of the two native containers reports its height
    await fireEvent.layout(screen.getByText(first.label).parent!, {
      height: first.height,
    });

    // Then
    expect(screen.queryByText("Scène initiale")).toBeNull();
    expect(read).not.toHaveBeenCalled();

    // When the other native container reports its height
    await fireEvent.layout(screen.getByText(second.label).parent!, {
      height: second.height,
    });

    // Then
    expect(screen.getByText("Scène initiale")).toBeOnTheScreen();
    expect(read).toHaveBeenCalledTimes(1);
  },
);

it("resets the selected scene in place when its reading context changes", async () => {
  const view = await render(<Example initialSelected="two" />);
  await layoutNativeTabs();
  await fireEvent.changeText(
    screen.getByLabelText("Note retenue"),
    "Position retenue",
  );
  await view.rerender(<Example initialSelected="two" resetKey="new" />);
  expect(screen.getByLabelText("Note retenue")).toHaveDisplayValue("");
  expect(
    screen.getByRole("tab", { name: "Deuxième", selected: true }),
  ).toBeVisible();
});

it("reserves at least ten points on each side of the label inside the selection", () => {
  // Given the tab and its inset indicator
  const { tabInset } = tokens.layout.selection;

  // When the label fills its natural width
  const clearance = tabInset - tokens.spacing.optical;

  // Then
  expect(clearance).toBeGreaterThanOrEqual(10);
});

it("keeps a fitted rail and its input in place through a reversed swipe and a settled change", async () => {
  // Given
  const onSelect = jest.fn();
  await render(
    <ThemeProvider>
      <SearchTabs
        selected="Équipes"
        onSelect={onSelect}
        toolbar={<Draft />}
        tabs={["Équipes", "Poules", "Clubs"].map((label) => ({
          id: label,
          label,
          content: <Text>Résultats {label}</Text>,
          preview: <Text>Aperçu {label}</Text>,
        }))}
      />
    </ThemeProvider>,
  );
  await layoutNativeTabs();
  const [teams, pools, clubs] = screen.getAllByRole("tab");
  // Native rounding can put the last edge one physical pixel past a fitted rail.
  const cell = { width: 119.33334, height: 44 };
  await fireEvent.layout(teams, { ...cell, x: 16 });
  await fireEvent.layout(pools, { ...cell, x: 135.33334 });
  await fireEvent.layout(clubs, {
    ...cell,
    x: 254.66667,
    width: cell.width + 1 / PixelRatio.get(),
  });
  const user = userEvent.setup();
  await user.type(screen.getByLabelText("Note retenue"), "Volley");
  jest.mocked(ScrollView.prototype.scrollTo).mockClear();

  // When
  await scrollNativeTabs(0.9, true);
  await scrollNativeTabs(0, true);

  // Then
  expect(onSelect).not.toHaveBeenCalled();
  expect(screen.getByRole("tab", { selected: true })).toBe(teams);
  expect(
    screen.getByText("Aperçu Poules", { includeHiddenElements: true }),
  ).toBeOnTheScreen();

  // When
  await scrollNativeTabs(2, true);

  // Then
  expect(onSelect).toHaveBeenCalledTimes(1);
  expect(onSelect).toHaveBeenCalledWith("Clubs");
  expect(screen.getByRole("tab", { selected: true })).toBe(clubs);
  expect(screen.getByLabelText("Note retenue")).toHaveDisplayValue("Volley");
  expect(ScrollView.prototype.scrollTo).not.toHaveBeenCalled();
});

it.each([
  { width: 180, offset: 90, reducedMotion: false },
  { width: 180, offset: 90, reducedMotion: true },
  { width: 650, offset: 144, reducedMotion: true },
])(
  "reveals a $width point tab on a compact rail with reduced motion set to $reducedMotion",
  async ({ width, offset, reducedMotion }) => {
    // Given
    jest
      .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
      .mockResolvedValue(reducedMotion);
    await render(<Example />);
    await layoutNativeTabs(320);
    const next = screen.getByRole("tab", { name: "Deuxième" });
    // The native tab is wider than its equal share and extends beyond the viewport.
    await fireEvent.layout(next, { x: 160, width, height: 44 });
    await fireEvent.layout(screen.getByRole("tab", { name: "Troisième" }), {
      x: 160 + width,
      width: 120,
      height: 44,
    });
    mockPagerCommands.animated.mockClear();
    mockPagerCommands.immediate.mockClear();
    const user = userEvent.setup();

    // When
    await user.press(next);

    // Then the native rail and pager both honor the motion preference.
    expect(ScrollView.prototype.scrollTo).toHaveBeenCalledWith({
      x: offset,
      animated: !reducedMotion,
    });
    expect(screen.getByRole("tab", { selected: true })).toBe(next);
    expect(screen.getByLabelText("Note retenue")).toBeOnTheScreen();
    expect(
      reducedMotion ? mockPagerCommands.immediate : mockPagerCommands.animated,
    ).toHaveBeenCalledWith(1);
    expect(
      reducedMotion ? mockPagerCommands.animated : mockPagerCommands.immediate,
    ).not.toHaveBeenCalled();
  },
);

it("mounts the available previews up front and admits content at settlement", async () => {
  // Given
  await render(<Example />);
  await layoutNativeTabs();

  expect(
    screen.getByText("Aperçu décoratif", { includeHiddenElements: true }),
  ).toBeOnTheScreen();
  expect(
    screen.getByText("Aperçu troisième scène", { includeHiddenElements: true }),
  ).toBeOnTheScreen();
  expect(screen.queryByText("Aperçu troisième scène")).toBeNull();

  // When
  await scrollNativeTabs(0.5);

  // Then
  expect(
    screen.getByRole("tab", { name: "Premier", selected: true }),
  ).toBeOnTheScreen();
  expect(screen.queryByText("Aperçu décoratif")).toBeNull();
  expect(
    screen.getByText("Aperçu décoratif", { includeHiddenElements: true }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByLabelText("Note retenue", { includeHiddenElements: true }),
  ).toBeNull();

  // When
  await scrollNativeTabs(1, true);

  // Then
  expect(
    screen.getByRole("tab", { name: "Deuxième", selected: true }),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Note retenue")).toBeOnTheScreen();
  expect(
    screen.queryByText("Aperçu décoratif", { includeHiddenElements: true }),
  ).toBeNull();
  expect(
    screen.getByText("Aperçu troisième scène", { includeHiddenElements: true }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByText("Dernière scène", { includeHiddenElements: true }),
  ).toBeNull();
});

it("keeps the selected tab and its draft when the compact layout widens", async () => {
  // Given
  await render(<Example />);
  await layoutNativeTabs(320);
  const user = userEvent.setup();
  await user.press(screen.getByRole("tab", { name: "Deuxième" }));
  await user.type(screen.getByLabelText("Note retenue"), "Brouillon");

  // When
  await layoutNativeTabs(400);

  // Then
  expect(
    screen.getByRole("tab", { name: "Deuxième", selected: true }),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Note retenue")).toHaveDisplayValue("Brouillon");
});

it("shows the preview of an invalidated scene until it is selected again", async () => {
  // Given
  const view = await render(<Example resetKey="criteria-a" />);
  await layoutNativeTabs();
  const user = userEvent.setup();
  await user.press(screen.getByRole("tab", { name: "Deuxième" }));
  await user.type(screen.getByLabelText("Note retenue"), "Ancienne lecture");
  await user.press(screen.getByRole("tab", { name: "Premier" }));

  // When
  await view.rerender(<Example resetKey="criteria-b" />);

  // Then: the replacement has not inherited the previous context's admission.
  expect(
    screen.getByText("Aperçu décoratif", { includeHiddenElements: true }),
  ).toBeOnTheScreen();
  expect(
    screen.queryByLabelText("Note retenue", { includeHiddenElements: true }),
  ).toBeNull();

  // When
  await user.press(screen.getByRole("tab", { name: "Deuxième" }));

  // Then
  expect(screen.getByLabelText("Note retenue")).toHaveDisplayValue("");

  // When
  await user.type(screen.getByLabelText("Note retenue"), "Nouvelle lecture");
  await view.rerender(<Example resetKey="criteria-a" />);

  // Then
  expect(
    screen.getByRole("tab", { name: "Deuxième", selected: true }),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Note retenue")).toHaveDisplayValue("");
});

it("does not admit a page briefly crossed before the swipe settles elsewhere", async () => {
  // Given
  await render(<Example />);
  await layoutNativeTabs();

  // When
  await scrollNativeTabs(1);
  await scrollNativeTabs(2, true);

  // Then
  expect(
    screen.getByRole("tab", { name: "Troisième", selected: true }),
  ).toBeOnTheScreen();
  expect(screen.getByText("Dernière scène")).toBeOnTheScreen();
  expect(
    screen.queryByLabelText("Note retenue", { includeHiddenElements: true }),
  ).toBeNull();
});

it("keeps the selected intermediate page if an earlier animated jump ends elsewhere", async () => {
  // Given
  jest
    .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
    .mockResolvedValue(false);
  await render(<Example />);
  await layoutNativeTabs();
  const user = userEvent.setup();
  mockPagerCommands.animated.mockReturnValueOnce(false);
  await user.press(screen.getByRole("tab", { name: "Troisième" }));
  await scrollNativeTabs(1);

  // When: native already reported this offset, so its same-offset command emits no event.
  mockPagerCommands.immediate.mockReturnValueOnce(false);
  await user.press(screen.getByRole("tab", { name: "Deuxième" }));
  await scrollNativeTabs(2, true);

  // Then
  expect(
    screen.getByRole("tab", { name: "Deuxième", selected: true }),
  ).toBeOnTheScreen();
  expect(screen.getByLabelText("Note retenue")).toBeOnTheScreen();
  expect(
    screen.queryByText("Dernière scène", { includeHiddenElements: true }),
  ).toBeNull();
});

it.each([
  { tab: "one", label: "Premier", offset: undefined },
  {
    tab: "two",
    label: "Deuxième",
    offset: { x: Dimensions.get("window").width, y: 0 },
  },
])(
  "keeps the pager's starting offset for $label after navigation",
  async ({ tab, label, offset }) => {
    // Given
    await render(<Example initialSelected={tab} />);
    expect(
      screen.getByRole("tab", { name: label, selected: true }),
    ).toBeOnTheScreen();
    expect(screen.getByTestId("native-tabs-pager").props.contentOffset).toEqual(
      offset,
    );
    await layoutNativeTabs();
    const user = userEvent.setup();

    // When
    await user.press(screen.getByRole("tab", { name: "Troisième" }));

    // Then: navigation keeps the coordinate fixed at the native entry value.
    expect(
      screen.getByRole("tab", { name: "Troisième", selected: true }),
    ).toBeOnTheScreen();
    expect(screen.getByTestId("native-tabs-pager").props.contentOffset).toEqual(
      offset,
    );
  },
);

it("directly admits the controlled replacement when the active scene is removed", async () => {
  // Given
  const readFirstScene = jest.fn();
  const view = await render(
    <Example initialSelected="two" readFirstScene={readFirstScene} />,
  );
  await layoutNativeTabs();
  mockPagerCommands.animated.mockClear();
  mockPagerCommands.immediate.mockClear();

  // When
  await view.rerender(
    <Example
      initialSelected="two"
      readFirstScene={readFirstScene}
      removeSecond
    />,
  );

  // Then
  expect(
    screen.getByRole("tab", { name: "Troisième", selected: true }),
  ).toBeOnTheScreen();
  expect(screen.getByText("Dernière scène")).toBeOnTheScreen();
  expect(readFirstScene).not.toHaveBeenCalled();
  expect(mockPagerCommands.immediate).toHaveBeenCalledTimes(1);
  expect(mockPagerCommands.immediate).toHaveBeenCalledWith(1);
  expect(mockPagerCommands.animated).not.toHaveBeenCalled();
});

it("uses nonanimated confirmation and preserves a visited draft while hiding the inactive scene", async () => {
  // Given
  jest.replaceProperty(Platform, "OS", "ios");
  jest
    .spyOn(AccessibilityInfo, "isReduceMotionEnabled")
    .mockResolvedValue(true);
  await render(<Example />);
  await layoutNativeTabs();
  const user = userEvent.setup();
  await user.press(screen.getByRole("tab", { name: "Deuxième" }));
  await user.type(screen.getByLabelText("Note retenue"), "Brouillon conservé");

  // When
  await user.press(screen.getByRole("tab", { name: "Premier" }));

  // Then
  expect(screen.queryByLabelText("Note retenue")).toBeNull();
  expect(
    screen.getByDisplayValue("Brouillon conservé", {
      includeHiddenElements: true,
    }),
  ).toBeTruthy();

  // When
  await user.press(screen.getByRole("tab", { name: "Deuxième" }));

  // Then
  expect(screen.getByDisplayValue("Brouillon conservé")).toBeOnTheScreen();
});
