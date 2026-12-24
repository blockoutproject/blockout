package com.blockout.collector.acquisition.application;

import com.blockout.collector.acquisition.application.DiscoverSeasonSources.Qualification;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Qualifies the exact admitted candidate and uses the existing one-attempt terminal handoff. */
@Service
@RequiredArgsConstructor
public class QualifySource {
  private final DiscoverSeasonSources discovery;
  private final CollectorLifecycle lifecycle;
  private final Clock clock;

  /**
   * Qualifies the frozen candidate retained by admission and submits its terminal evidence once.
   *
   * @param context confirmed candidate capability
   */
  public void execute(CollectorLifecycle.AdmittedCycle context) {
    if (context.getCycle().sourceBindingId() == null) {
      throw new IllegalArgumentException("Candidate context required");
    }
    context.nextReadOrdinal();
    Qualification evidence = discovery.qualify(context.getCycle().candidate());
    submit(context, evidence);
  }

  /** Submit the terminal evidence once after the adapter finishes its last exchange. */
  public void submit(CollectorLifecycle.AdmittedCycle context, Qualification evidence) {
    lifecycle.validate(
        context,
        new CollectionBackend.Validation(
            context.getCycle().id(),
            evidence.state(),
            clock.instant(),
            evidence.seasonEvidence(),
            evidence.reason(),
            evidence.reasonType()));
  }
}
