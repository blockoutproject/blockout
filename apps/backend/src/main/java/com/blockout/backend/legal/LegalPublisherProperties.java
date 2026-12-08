package com.blockout.backend.legal;

import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Deployment-supplied publisher details intended for public display on legal pages.
 *
 * @param name legal name of the publisher and controller
 * @param siren registration number displayed on the imprint
 * @param address optional business address
 * @param phone optional business telephone number
 */
@ConfigurationProperties("blockout.legal.publisher")
record LegalPublisherProperties(String name, String siren, String address, String phone) {
  LegalPublisherProperties {
    name = Objects.toString(name, "").strip();
    siren = Objects.toString(siren, "").strip();
    address = Objects.toString(address, "").strip();
    phone = Objects.toString(phone, "").strip();
  }
}
