package dev.argus.server.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * In the Docker image the server also serves the built dashboard. Its pages exist
 * only in the browser, so opening or reloading one has to return index.html.
 * Keep the list in step with web/src/router.js.
 */
@Configuration
public class DashboardPages implements WebMvcConfigurer {

	@Override
	public void addViewControllers(ViewControllerRegistry registry) {
		for (String page : new String[] { "/login", "/signup", "/projects/{id}", "/projects/{id}/sourcemaps", "/issues/{id}" }) {
			registry.addViewController(page).setViewName("forward:/index.html");
		}
	}
}
