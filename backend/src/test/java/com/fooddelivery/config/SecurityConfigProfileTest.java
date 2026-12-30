package com.fooddelivery.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.JwtAuthenticationFilter;
import com.fooddelivery.security.JwtService;
import com.fooddelivery.security.SpaCsrfTokenRequestHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

class SecurityConfigProfileTest {
    @Test
    void adminBootstrapContextStartsWithoutHttpSecurityOrSecurityFilterChain() {
        new ApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().setActiveProfiles("admin-bootstrap"))
                .withUserConfiguration(SecurityConfig.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(SecurityConfig.class);
                    assertThat(context).doesNotHaveBean(HttpSecurity.class);
                    assertThat(context).doesNotHaveBean(SecurityFilterChain.class);
                });
    }

    @Test
    void normalWebProfileStillCreatesTheApplicationSecurityFilterChain() {
        new WebApplicationContextRunner()
                .withInitializer(context -> context.getEnvironment().setActiveProfiles("seedless-demo"))
                .withUserConfiguration(SecurityConfig.class, WebSecurityTestConfiguration.class)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(SecurityConfig.class);
                    assertThat(context).hasSingleBean(SecurityFilterChain.class);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    static class WebSecurityTestConfiguration {
        @Bean
        JwtAuthenticationFilter jwtAuthenticationFilter() {
            return new JwtAuthenticationFilter(mock(JwtService.class), mock(ApiAuthenticationEntryPoint.class));
        }

        @Bean
        ApiAuthenticationEntryPoint authenticationEntryPoint() {
            return mock(ApiAuthenticationEntryPoint.class);
        }

        @Bean
        CookieCsrfTokenRepository csrfTokenRepository() {
            return CookieCsrfTokenRepository.withHttpOnlyFalse();
        }

        @Bean
        CsrfTokenRequestHandler csrfTokenRequestHandler() {
            return new SpaCsrfTokenRequestHandler();
        }
    }
}
