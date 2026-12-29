import { useStackScreenOptions } from "@/shared/native/stack-screen-options";
import { useDiscovery } from "@/features/onboarding/discovery-provider";
import { Stack } from "expo-router";

/** Keeps ordinary help and explicit sign-in under the root public gates. */
export default function RecoveryLayout() {
  const screenOptions = useStackScreenOptions();
  const discovery = useDiscovery();
  return (
    <Stack screenOptions={screenOptions}>
      <Stack.Protected guard={discovery.complete}>
        <Stack.Screen name="sign-in" />
      </Stack.Protected>
      <Stack.Screen name="support" />
    </Stack>
  );
}
