package com.blockout.collector.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Additional limits for all FFVB readers, including discovery, club sheets and retries.
 *
 * @param peakPeriod minimum period during a fast passage
 * @param concurrency optional lower FFVB ceiling without changing the other providers
 * @param startsPerMinute optional rolling cap in place of the shared permit count
 */
@Validated
@ConfigurationProperties("blockout.acquisition.ffvb-budget")
public record FfvbLimits(
    @NotNull @DurationMin(millis = 200) Duration peakPeriod,
    @Positive Integer startsPerMinute,
    @Positive @Max(4) Integer concurrency) {}
