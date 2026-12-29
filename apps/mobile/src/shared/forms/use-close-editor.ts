import { useNavigation, useRoute } from "expo-router";
import { StackActions } from "expo-router/react-navigation";

/** Close this visit even beneath another draft. A direct entry needs its own overview. */
export function useCloseEditor() {
  const navigation = useNavigation();
  const { key } = useRoute();

  return function close() {
    const stack = navigation.getState();
    const index = stack?.routes.findIndex((route) => route.key === key);
    if (!stack || index === -1) {
      return;
    }
    const action =
      index === 0 ? StackActions.replace("index") : StackActions.pop();
    navigation.dispatch({ ...action, source: key, target: stack.key });
  };
}
