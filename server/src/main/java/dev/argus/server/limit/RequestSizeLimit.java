package dev.argus.server.limit;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.io.IOException;

/** Refuses large bodies before they are read into memory. The field limits on EventPayload apply only after that. */
@Configuration
@EnableConfigurationProperties(LimitProperties.class)
public class RequestSizeLimit implements WebMvcConfigurer, HandlerInterceptor {

	static final int MAX_BYTES = 256 * 1024;

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(this).addPathPatterns("/api/**")
				.excludePathPatterns("/api/sourcemaps/**"); // has its own, larger limit
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
			throws IOException {
		if (request.getContentLengthLong() > MAX_BYTES) {
			response.sendError(HttpStatus.CONTENT_TOO_LARGE.value());
			return false;
		}
		// A chunked body does not say how long it is. Browsers always send the length for the bodies used here.
		if (request.getHeader(HttpHeaders.TRANSFER_ENCODING) != null) {
			response.sendError(HttpStatus.LENGTH_REQUIRED.value());
			return false;
		}
		return true;
	}
}
