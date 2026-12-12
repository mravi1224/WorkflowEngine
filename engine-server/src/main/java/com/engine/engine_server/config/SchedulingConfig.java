package com.engine.engine_server.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("!api")
@EnableScheduling
public class SchedulingConfig {
}
