import { createContext, useContext, useLayoutEffect } from "react";

/** Defer automatic presentation while a reader-initiated native modal is open. */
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
