import { createContext, useContext, useLayoutEffect } from "react";

/** Defer automatic announcements and shake prompts while a native modal is open. */
export const ContentModalVisibility = createContext<
  ((visible: boolean) => void) | null
>(null);

export function useContentModalVisibility(visible: boolean) {
  const setVisible = useContext(ContentModalVisibility);
  useLayoutEffect(() => {
    if (visible && setVisible) {
      setVisible(true);
      return () => setVisible(false);
    }
  }, [setVisible, visible]);
}

/** Track the native presentation only, independently of any work on its result. */
export function useNativePresentation() {
  const setVisible = useContext(ContentModalVisibility);

  return function present<T>(operation: Promise<T>) {
    setVisible?.(true);
    return operation.finally(() => setVisible?.(false));
  };
}
