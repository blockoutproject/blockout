package com.blockout.backend.accounts.infrastructure;

import com.auth0.client.mgmt.ManagementApi;
import com.auth0.client.mgmt.core.ManagementException;
import com.auth0.client.mgmt.types.GetUserRequestParameters;
import com.auth0.client.mgmt.types.GetUserResponseContent;
import com.blockout.backend.accounts.application.PrincipalReader;
import com.blockout.backend.accounts.application.exception.AccountUnavailableException;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;

/** Official Management SDK adapter; requests only exact-principal evidence, never name or photo. */
@Slf4j
@RequiredArgsConstructor
class Auth0PrincipalClient implements PrincipalReader {
  private final Optional<ManagementApi> management;
  private final Validator validator;
  private final String expectedIssuer;

  /** {@inheritDoc} */
  @Override
  public String readEmail(String issuer, String subject) {
    if (!expectedIssuer.equals(issuer)) {
      throw new AccountUnavailableException();
    }
    ManagementApi client = management.orElseThrow(AccountUnavailableException::new);
    try {
      GetUserResponseContent principal =
          client
              .users()
              .get(
                  subject,
                  GetUserRequestParameters.builder()
                      .fields("user_id,email")
                      .includeFields(true)
                      .build());
      if (principal.getUserId().filter(subject::equals).isEmpty()) {
        throw new AccountUnavailableException();
      }
      String candidate = principal.getEmail().orElse(null);
      return validator.validate(new ProviderEmail(candidate)).isEmpty() ? candidate : null;
    } catch (ManagementException
        | OAuth2AuthorizationException
        | AccountUnavailableException failure) {
      log.atWarn()
          .addKeyValue("operation", "account_principal_read")
          .addKeyValue("provider", "auth0")
          .addKeyValue("outcome", "unavailable")
          .log("Principal evidence unavailable");
      throw new AccountUnavailableException(failure);
    }
  }

  /** Native validation of a usable provider value; email never determines business identity. */
  private record ProviderEmail(@NotBlank @Email String email) {}
}
