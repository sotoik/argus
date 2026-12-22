package dev.argus.server.limit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("argus.limits")
public record LimitProperties(
		@DefaultValue("300") int ingestPerMinute,
		@DefaultValue("20") int loginsPer15Minutes,
		@DefaultValue("10") int signupsPerHour) {
}
