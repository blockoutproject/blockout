import { act, render, screen } from "@testing-library/react-native";
import { Dimensions, Text } from "react-native";
import { tokens } from "@/shared/theme/tokens";
import { ActionGroup } from "../action-group";

it("stacks ordinary commands with only the shared action gap", async () => {
  // Given
  await render(
    <ActionGroup>
      <Text>Enregistrer</Text>
      <Text>Annuler</Text>
    </ActionGroup>,
  );

  // When
  const group = screen.getByText("Enregistrer").parent;

  // Then
  expect(group).toBe(screen.getByText("Annuler").parent);
  expect(group).toHaveStyle({ gap: tokens.layout.actions.gap });
  expect(group).not.toHaveStyle({ flexDirection: "row" });
});

it("keeps optional commands in order and lets their columns reflow as text grows", async () => {
  // Given: actual row wrapping at the available parent width belongs to native layout.
  const window = Dimensions.get("window");
  const display = Dimensions.get("screen");

  function setFontScale(fontScale: number) {
    return act(async () =>
      Dimensions.set({
        window: { ...window, width: 320, fontScale },
        screen: { ...display, width: 320, fontScale },
      }),
    );
  }

  try {
    await setFontScale(1);
    await render(
      <ActionGroup adaptive>
        <Text>Approuver</Text>
        {false}
        <Text>Refuser</Text>
      </ActionGroup>,
    );
    const first = screen.getByText("Approuver").parent!;
    const second = screen.getByText("Refuser").parent!;
    expect(first.parent).toHaveStyle({
      gap: tokens.layout.actions.gap,
      flexDirection: "row",
      flexWrap: "wrap",
    });
    expect(first.parent?.children).toEqual([first, second]);
    expect(tokens.layout.actions.minColumnWidth).toBeGreaterThan(0);
    expect(first).toHaveStyle({
      flexBasis: tokens.layout.actions.minColumnWidth,
      flexGrow: 1,
    });

    // When
    await setFontScale(2);

    // Then: each command keeps its mounted slot and uses the whole line.
    expect(first.parent).not.toHaveStyle({ flexDirection: "row" });
    expect(first).not.toHaveStyle({ flexGrow: 1 });
    expect(second).not.toHaveStyle({ flexGrow: 1 });
    expect(screen.getByText("Approuver").parent).toBe(first);
    expect(screen.getByText("Refuser").parent).toBe(second);

    // Restore the original scale in place, keeping the compact viewport.
    await setFontScale(1);
    expect(first.parent).toHaveStyle({
      flexDirection: "row",
      flexWrap: "wrap",
    });
    expect(screen.getByText("Refuser").parent).toBe(second);
  } finally {
    await act(async () => Dimensions.set({ window, screen: display }));
  }
});
