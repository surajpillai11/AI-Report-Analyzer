package com.surajpillai.reportanalyzer;

import com.surajpillai.reportanalyzer.config.AuthCookieProperties;
import com.surajpillai.reportanalyzer.config.CorsProperties;
import com.surajpillai.reportanalyzer.config.IngestionProperties;
import com.surajpillai.reportanalyzer.config.JwtProperties;
import com.surajpillai.reportanalyzer.config.RagProperties;
import com.surajpillai.reportanalyzer.config.RateLimitProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * AI Report Analyzer - Intelligent Document Summarization &amp; Conversational Assistant
 * built on Retrieval-Augmented Generation.
 *
 * <p>Runtime baseline: Java 21, Spring Boot 4.1, Spring AI 2.0, Spring Security 7.
 */
@SpringBootApplication
@EnableAsync
@EnableConfigurationProperties({
        JwtProperties.class,
        AuthCookieProperties.class,
        IngestionProperties.class,
        RagProperties.class,
        RateLimitProperties.class,
        CorsProperties.class
})
public class ReportAnalyzerApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReportAnalyzerApplication.class, args);
    }
}
