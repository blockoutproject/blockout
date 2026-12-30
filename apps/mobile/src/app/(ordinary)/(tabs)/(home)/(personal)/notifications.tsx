import { NotificationsScreen } from "@/features/notifications/screens/notifications-screen";
import { NativeStackPage } from "@/shared/components/native-stack-page";

/** Home keeps one native Back destination through all inbox and account states. */
export default function NotificationsRoute() {
  return (
    <NativeStackPage title="Notifications">
      <NotificationsScreen />
    </NativeStackPage>
  );
}
