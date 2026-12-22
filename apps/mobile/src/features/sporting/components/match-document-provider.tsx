import { useRouter } from "expo-router";
import {
  createContext,
  type Dispatch,
  type PropsWithChildren,
  type SetStateAction,
  useContext,
  useId,
  useLayoutEffect,
  useState,
} from "react";
import type {
  MatchDetailResponse,
  MatchDocumentKindEnum,
} from "../../../../.generated/schemas/index.zod";

interface Opening {
  owner: string;
  matchId: string;
  kind: MatchDocumentKindEnum;
}

export const MatchDocumentContext = createContext<{
  opening?: Opening;
  setOpening: Dispatch<SetStateAction<Opening | undefined>>;
} | null>(null);

/** Only the in-memory Match visit can open a document. The file stays in the reader. */
export function MatchDocumentProvider({
  children,
}: Readonly<PropsWithChildren>) {
  const [opening, setOpening] = useState<Opening>();
  return (
    <MatchDocumentContext value={{ opening, setOpening }}>
      {children}
    </MatchDocumentContext>
  );
}

/** A retained Match still owns eligibility while the reader or assistance has focus. */
export function useOpenMatchDocument(
  matchId: string,
  documents: MatchDetailResponse["documents"] | undefined,
) {
  const router = useRouter();
  const owner = useId();
  const { opening, setOpening } = useContext(MatchDocumentContext) ?? {};
  const eligible =
    opening?.matchId === matchId &&
    documents?.some(({ kind }) => kind === opening.kind);

  useLayoutEffect(() => {
    if (opening?.owner !== owner) {
      return;
    }
    if (!eligible) {
      setOpening?.(undefined);
      return;
    }
    return () =>
      setOpening?.((current) => (current === opening ? undefined : current));
  }, [eligible, opening, owner, setOpening]);

  return (kind: MatchDocumentKindEnum) => {
    if (setOpening && documents?.some((item) => item.kind === kind)) {
      setOpening({ owner, matchId, kind });
      router.push("/match-document");
    }
  };
}
