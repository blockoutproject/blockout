package com.blockout.backend.collection.application.service;

import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

/** Load the shipped schedule defaults independently of host overrides and local files. */
final class ScheduleTestInitializer extends ConfigDataApplicationContextInitializer {
  @Override
  public void initialize(ConfigurableApplicationContext context) {
    MutablePropertySources sources = context.getEnvironment().getPropertySources();
    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
    TestPropertyValues.of("spring.config.location=classpath:/application.yaml").applyTo(context);
    super.initialize(context);
  }
}
