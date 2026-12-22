import { useRef } from "react";

/** Blocks a second native action before validation renders. RHF and the mutation still drive the UI. */
export function useSubmitGuard() {
  const pending = useRef(false);

  async function run(submit: () => Promise<void>) {
    if (pending.current) {
      return;
    }
    pending.current = true;
    try {
      await submit();
    } finally {
      pending.current = false;
    }
  }

  return { run, isPending: () => pending.current };
}
