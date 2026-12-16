package com.blockout.backend.sporting.api;

import com.blockout.backend.access.application.MaintenanceAdmission;
import com.blockout.backend.config.HttpConfiguration;
import com.blockout.backend.config.SecurityConfiguration;
import com.blockout.backend.shared.http.ApiExceptionHandler;
import com.blockout.backend.sporting.application.ReadMatchCalendar;
import com.blockout.backend.sporting.application.ReadMatchDocument;
import com.blockout.backend.sporting.application.ReadSportingResources;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Real public consultation and security with controlled application reads and admission. */
@WebMvcTest(ConsultationController.class)
@Import({
  HttpConfiguration.class,
  SecurityConfiguration.class,
  ConsultationApiMapperImpl.class,
  SportingExceptionHandler.class,
  ApiExceptionHandler.class
})
abstract class ConsultationWebMvcFixture {
  @Autowired MockMvc mvc;
  @MockitoBean ReadSportingResources resources;
  @MockitoBean ReadMatchCalendar calendars;
  @MockitoBean ReadMatchDocument documents;
  @MockitoBean MaintenanceAdmission admission;
}
