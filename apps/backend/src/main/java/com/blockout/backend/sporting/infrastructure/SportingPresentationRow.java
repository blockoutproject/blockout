package com.blockout.backend.sporting.infrastructure;

import com.blockout.backend.generated.ingestion.model.CollectionProviderEnum;
import java.util.UUID;

/**
 * Scalar presentation facts shared by single and batch reads, without loading retained image bytes.
 *
 * @param id original resource identity
 * @param sourceName current attributable name
 * @param manualName independent full-name override
 * @param manualShortName independent short-name override when supported
 * @param provider team source, or null for another resource
 * @param logo current manual artwork metadata
 * @param sourceLogo accepted professional source artwork metadata
 * @param clubId optional team club
 * @param clubLogo artwork metadata of the optional club
 */
record SportingPresentationRow(
    UUID id,
    String sourceName,
    String manualName,
    String manualShortName,
    CollectionProviderEnum provider,
    SportingLogo logo,
    SportingLogo sourceLogo,
    UUID clubId,
    SportingLogo clubLogo) {}
