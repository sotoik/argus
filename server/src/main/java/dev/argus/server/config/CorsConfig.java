package dev.argus.server.config;

import dev.argus.server.ingest.IngestController;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Only the ingest endpoint is open to other origins: the SDK runs on whatever
 * site installed it. The dashboard API stays same-origin.
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

	@Override
	public void addCorsMappings(CorsRegistry registry) {
		registry.addMapping("/api/ingest/**")
				.allowedOrigins("*")
				.allowedMethods("POST")
				.allowedHeaders("Content-Type", IngestController.KEY_HEADER)
				.exposedHeaders(HttpHeaders.RETRY_AFTER) // otherwise the browser hides it from the SDK
				.maxAge(3600);
	}
}
