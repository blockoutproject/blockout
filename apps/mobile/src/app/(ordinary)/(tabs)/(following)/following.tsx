import { Redirect } from "expo-router";
import { useAccountSession } from "@/features/accounts/current-account";
import { FollowingScreen } from "@/features/following/screens/following-screen";

/** A direct guest link returns to public Search without mounting private reads. */
export default function FollowingRoute() {
  const session = useAccountSession();
  return session.status === "guest" ? (
    <Redirect href="/search" />
  ) : (
    <FollowingScreen />
  );
}
