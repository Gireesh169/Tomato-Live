package com.tomatolive.modules.dispatch.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties({ScoringProperties.class, BatchingProperties.class})
public class DispatchIntelligenceConfig {
}
