package com.saravanan.erp.platform.web;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** Problem Details error handling for a service's REST API. Import it from the service application. */
@Configuration(proxyBeanMethods = false)
@Import(ApiExceptionHandler.class)
public class PlatformApiConfiguration {
}
