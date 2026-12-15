package com.blockout.backend.testsupport;

import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.Getter;
import org.springframework.boot.restclient.observation.ObservationRestClientCustomizer;
import org.springframework.http.client.observation.DefaultClientRequestObservationConvention;
import org.springframework.web.client.RestClient;

/** Captures client timers, trace attributes and errors without an exporter. */
public final class HttpClientObservations implements ObservationHandler<Observation.Context> {
  @Getter private final List<String> attributes = new CopyOnWriteArrayList<>();
  @Getter private final List<Throwable> errors = new CopyOnWriteArrayList<>();
  @Getter private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  public void observe(RestClient.Builder builder) {
    ObservationRegistry registry = ObservationRegistry.create();
    registry
        .observationConfig()
        .observationHandler(new DefaultMeterObservationHandler(meters))
        .observationHandler(this);
    new ObservationRestClientCustomizer(registry, new DefaultClientRequestObservationConvention())
        .customize(builder);
  }

  @Override
  public boolean supportsContext(Observation.Context context) {
    return true;
  }

  @Override
  public void onError(Observation.Context context) {
    errors.add(context.getError());
  }

  @Override
  public void onStop(Observation.Context context) {
    attributes.add(context.getAllKeyValues().toString());
  }
}
