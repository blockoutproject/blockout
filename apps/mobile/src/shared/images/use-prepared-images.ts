import type { File } from "expo-file-system";
import { useEffect, useRef } from "react";
import { deleteOwnedImage } from "./delete-owned-image";

/** Only prepared copies belong to the draft. A single active upload can outlive its editor. */
export function usePreparedImages() {
  const files = useRef<Set<File> | undefined>(undefined);
  const upload = useRef<Promise<unknown> | undefined>(undefined);

  function release(file: File | undefined) {
    if (!file || !files.current?.delete(file)) {
      return;
    }
    const remove = () => deleteOwnedImage(file);
    if (upload.current) {
      void upload.current.then(remove, remove);
    } else {
      remove();
    }
  }

  useEffect(() => {
    const owned = new Set<File>();
    files.current = owned;
    return () => {
      owned.forEach(release);
      files.current = undefined;
    };
  }, []);

  return {
    isActive: () => files.current !== undefined,
    /** A native preparation may finish after the editor has already left. */
    keep(file: File) {
      if (!files.current) {
        deleteOwnedImage(file);
        return false;
      }
      files.current.add(file);
      return true;
    },
    release,
    async retainUntil(attempt: Promise<unknown>) {
      upload.current = attempt;
      try {
        await attempt;
      } finally {
        upload.current = undefined;
      }
    },
  };
}
