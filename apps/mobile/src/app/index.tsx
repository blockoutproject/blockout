import { useRouter, useSegments } from "expo-router";
import { useEffect } from "react";
import { useAccountSession } from "@/features/accounts/current-account";
import { homeHref } from "@/shared/native/home-href";
import { ApiError } from "@/shared/api/api-fetch";

/** Selects the first real destination; explicit guest navigation opens Home directly. */
export default function EntryRoute() {
  const router = useRouter();
  const entryActive = useSegments().length === 0;
  const session = useAccountSession();
  const connection = session.connection;
  const connectionFailed =
    connection.isError &&
    !(
      connection.error instanceof ApiError &&
      connection.error.kind === "cancelled"
    );
  const destination =
    session.subject && !connection.isPending && !connectionFailed
      ? homeHref
      : "/sign-in";
  // A protected route can hand off to this entry before it emits a focus event.
  useEffect(() => {
    if (entryActive) {
      router.replace(destination);
    }
  }, [destination, entryActive, router]);
  return null;
}
