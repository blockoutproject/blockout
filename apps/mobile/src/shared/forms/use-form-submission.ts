import { useRef } from "react";

/** Reserve the first press before RHF validation. RHF and the mutation still own visible progress. */
export function useFormSubmission() {
  const pending = useRef(false);
  return {
    isPending: () => pending.current,
    async run(submit: () => Promise<void>) {
      if (pending.current) {
        return;
      }
      pending.current = true;
      try {
        await submit();
      } finally {
        pending.current = false;
      }
    },
  };
}
