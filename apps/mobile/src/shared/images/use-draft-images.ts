import type { File } from "expo-file-system";
import { useCallback, useEffect, useRef } from "react";
import { deleteOwnedImage } from "./delete-owned-image";

/** Owns prepared copies for one mounted editor and its single in-flight send. Never pass picker originals. */
export function useDraftImages() {
  const files = useRef<Set<File> | null>(null);
  const upload = useRef<Promise<unknown> | undefined>(undefined);

  const release = useCallback((file: File) => {
    if (!files.current?.delete(file)) {
      return;
    }
    const remove = () => deleteOwnedImage(file);
    if (upload.current) {
      void upload.current.then(remove, remove);
    } else {
      remove();
    }
  }, []);

  useEffect(() => {
    const owned = new Set<File>();
    files.current = owned;
    return () => {
      owned.forEach(release);
      files.current = null;
    };
  }, [release]);

  /** A native preparation can finish after the editor has gone away. */
  function add(file: File) {
    if (!files.current) {
      deleteOwnedImage(file);
      return false;
    }
    files.current.add(file);
    return true;
  }

  function retainUntil(attempt: Promise<unknown>) {
    upload.current = attempt;
    const done = () => {
      if (upload.current === attempt) {
        upload.current = undefined;
      }
    };
    void attempt.then(done, done);
  }

  return { add, release, retainUntil, isActive: () => files.current !== null };
}
