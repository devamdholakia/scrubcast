package dev.scrubcast.agent;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

// Off in tests, which call the jobs themselves
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "scrubcast.scheduling.enabled", matchIfMissing = true)
public class SchedulingConfig {}
