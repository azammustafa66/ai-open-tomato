package com.tomato.live.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;

/**
 * Full application context against Testcontainers Postgres + Redis. Every integration test uses
 * this same annotation so Spring's context cache shares one context (and one pair of containers).
 * The eval hook is on here because later phases create their actors through it.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = "tomato.eval.enabled=true")
@AutoConfigureMockMvc
@Import(TestcontainersConfig.class)
public @interface IntegrationTest {}
