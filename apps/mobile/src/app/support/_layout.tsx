import { useStackScreenOptions } from "@/shared/native/stack-screen-options";
import { useContext, useEffect } from "react";
import { SupportEntry } from "@/features/support/support-entry";
import { Stack } from "expo-router";
import { useAccessAdmission } from "@/features/access/queries/use-access-admission";
import { SupportJourney } from "@/features/support/screens/support-journey";
import { useSheetScreenOptions } from "@/shared/components/sheet";

/** A direct choice link retains the ordinary support form behind its native sheet. */
export const unstable_settings = { anchor: "index" };

/** Owns one support visit across its form and choice routes, under the root's existing F12 public gates. */
export default function SupportLayout() {
  const screenOptions = useStackScreenOptions();
  const { origin, setOrigin } = useContext(SupportEntry) ?? {};
  useEffect(() => () => setOrigin?.(undefined), [setOrigin]);
  const admitted = useAccessAdmission().ordinary;
  const sheetOptions = useSheetScreenOptions();
  return (
    <SupportJourney admitted={admitted} origin={origin ?? {}}>
      <Stack screenOptions={screenOptions}>
        <Stack.Screen name="index" />
        <Stack.Screen name="choice" options={sheetOptions} />
      </Stack>
    </SupportJourney>
  );
}
