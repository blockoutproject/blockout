import type { ReactNode } from "react";
import { PageContent, PageScrollView } from "@/shared/components/page";
import {
  ReadFeedback,
  type ReadFeedbackQuery,
} from "@/shared/components/read-feedback";
import { ScreenState } from "@/shared/components/screen-state";

/** A failed tab read replaces its results, leaving independent links and season choices usable. */
export function SportingReadError({
  children,
  query,
  onRetry,
}: Readonly<{
  children?: ReactNode;
  query: ReadFeedbackQuery;
  onRetry: () => Promise<void>;
}>) {
  return (
    <PageScrollView>
      {children && <PageContent>{children}</PageContent>}
      <ScreenState>
        <ReadFeedback
          failed
          query={query}
          loadingContent={null}
          onRetry={onRetry}
        />
      </ScreenState>
    </PageScrollView>
  );
}
