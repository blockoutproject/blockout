import type { SportingSeasonResponse } from "../../../../.generated/schemas/index.zod";
import {
  FollowControl,
  FollowerCount,
  type FollowStateRead,
  type FollowingTarget,
} from "@/features/following";

/** Current public target/season; F06 owns the private relationship and independent public count. */
export interface SportingActionsProps {
  target: FollowingTarget;
  season: SportingSeasonResponse;
  /** The route shares this same reader with F03's initial composition. */
  read: FollowStateRead;
}

/** F06 keeps the shared action/audience row stable inside the identity and resets only its private control state. */
export function SportingActions(props: Readonly<SportingActionsProps>) {
  return (
    <FollowControl
      target={props.target}
      season={props.season}
      read={props.read}
      audience={<FollowerCount target={props.target} />}
    />
  );
}
