package com.blockout.backend.accounts.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Opts in to observing and measuring authenticated daily account activity. */
@ConfigurationProperties("blockout.accounts.activity")
record AccountActivityProperties(boolean enabled) {}
