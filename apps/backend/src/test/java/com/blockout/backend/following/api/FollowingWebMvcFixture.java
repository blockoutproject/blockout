package com.blockout.backend.following.api;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.blockout.backend.access.application.AccessSettingsStore;
import com.blockout.backend.access.application.ActionAuthorization;
import com.blockout.backend.access.application.CurrentPermissions;
import com.blockout.backend.access.application.MaintenanceAdmission;
import com.blockout.backend.access.application.PermissionStore;
import com.blockout.backend.access.domain.MaintenanceSettings;
import com.blockout.backend.accounts.api.CurrentAccount;
import com.blockout.backend.accounts.application.AccountAccess;
import com.blockout.backend.config.HttpConfiguration;
import com.blockout.backend.config.SecurityConfiguration;
import com.blockout.backend.following.application.FollowState;
import com.blockout.backend.following.application.ReadFollowLists;
import com.blockout.backend.following.application.ReadFollowOptions;
import com.blockout.backend.following.application.ReadFollowerCount;
import com.blockout.backend.following.application.ReadPersonalCalendar;
import com.blockout.backend.shared.http.ApiExceptionHandler;
import com.blockout.backend.sporting.api.ConsultationApiMapperImpl;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Real following routes, identity and maintenance admission with controlled application and SQL
 * boundaries.
 */
@WebMvcTest(FollowingController.class)
@Import({
  SecurityConfiguration.class,
  HttpConfiguration.class,
  ApiExceptionHandler.class,
  FollowingExceptionHandler.class,
  FollowingRequest.class,
  CurrentAccount.class,
  MaintenanceAdmission.class,
  ActionAuthorization.class,
  CurrentPermissions.class,
  FollowingApiMapperImpl.class,
  ConsultationApiMapperImpl.class
})
abstract class FollowingWebMvcFixture {
  static final UUID ACCOUNT = UUID.fromString("00000000-0000-4000-8000-000000000001");
  static final String ISSUER = "https://identity.example.invalid/";

  @Autowired MockMvc mvc;
  @MockitoBean ReadFollowerCount counts;
  @MockitoBean FollowState state;
  @MockitoBean ReadFollowOptions options;
  @MockitoBean ReadPersonalCalendar calendars;
  @MockitoBean ReadFollowLists lists;
  @MockitoBean AccountAccess accounts;
  @MockitoBean AccessSettingsStore settings;
  @MockitoBean PermissionStore permissions;
  @MockitoBean PlatformTransactionManager transactions;

  /** Provides ordinary F12 admission without implying current-account success. */
  @BeforeEach
  void admission() {
    when(settings.maintenance()).thenReturn(new MaintenanceSettings(false, "Prepared", null));
  }

  static RequestPostProcessor mobile() {
    return jwt().jwt(token -> token.issuer(ISSUER).subject("subject").claim("azp", "mobile-test"));
  }

  static RequestPostProcessor administrator() {
    return jwt()
        .jwt(
            token ->
                token
                    .issuer(ISSUER)
                    .subject("subject")
                    .claim("azp", "mobile-test")
                    .claim("roles", "administrator"));
  }
}
