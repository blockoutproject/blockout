package com.blockout.backend.testsupport;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import lombok.Getter;
import org.springframework.boot.restclient.observation.ObservationRestClientCustomizer;
import org.springframework.http.client.observation.DefaultClientRequestObservationConvention;
import org.springframework.web.client.RestClient;

/** Captures both metric and trace attributes from Boot's client instrumentation without export. */
public final class HttpClientObservations implements ObservationHandler<Observation.Context> {
  @Getter private final List<String> attributes = new CopyOnWriteArrayList<>();

  public void observe(RestClient.Builder builder) {
    ObservationRegistry registry = ObservationRegistry.create();
    registry.observationConfig().observationHandler(this);
    new ObservationRestClientCustomizer(registry, new DefaultClientRequestObservationConvention())
        .customize(builder);
  }

  @Override
  public boolean supportsContext(Observation.Context context) {
    return true;
  }

  @Override
  public void onStop(Observation.Context context) {
    attributes.add(context.getAllKeyValues().toString());
  }
}
