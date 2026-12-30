
package com.fooddelivery.config;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.access.AccessDeniedHandlerImpl;

import com.fooddelivery.security.ApiAuthenticationEntryPoint;
import com.fooddelivery.security.JwtAuthenticationFilter;

@Configuration
@EnableMethodSecurity
@Profile("!admin-bootstrap")
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final ApiAuthenticationEntryPoint authenticationEntryPoint;
    private final CookieCsrfTokenRepository csrfTokenRepository;
    private final CsrfTokenRequestHandler csrfTokenRequestHandler;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter,
                          ApiAuthenticationEntryPoint authenticationEntryPoint,
                          CookieCsrfTokenRepository csrfTokenRepository,
                          CsrfTokenRequestHandler csrfTokenRequestHandler) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.csrfTokenRepository = csrfTokenRepository;
        this.csrfTokenRequestHandler = csrfTokenRequestHandler;
    }
    
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        AccessDeniedHandler diagnosticAccessDeniedHandler = (request, response, exception) -> {
            String logoutPath = request.getContextPath() + "/api/v1/auth/logout";
            if (HttpMethod.POST.matches(request.getMethod())
                    && request.getRequestURI().equals(logoutPath)) {
                log.warn("CSRF/access-denied rejection for method={} requestURI={} exceptionType={}",
                        request.getMethod(), request.getRequestURI(), exception.getClass().getSimpleName());
            }
            new AccessDeniedHandlerImpl().handle(request, response, exception);
        };
        http.setSharedObject(AccessDeniedHandler.class, diagnosticAccessDeniedHandler);
        http
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .csrf(csrf -> csrf.csrfTokenRepository(csrfTokenRepository)
                .csrfTokenRequestHandler(csrfTokenRequestHandler)
                .ignoringRequestMatchers(request -> {
                String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
                boolean bearerRequest = authorization != null
                        && authorization.regionMatches(true, 0, "Bearer ", 0, 7);
                boolean publicAuthPost = HttpMethod.POST.matches(request.getMethod())
                        && (request.getRequestURI().equals(request.getContextPath() + "/api/v1/auth/register")
                        || request.getRequestURI().equals(request.getContextPath() + "/api/v1/auth/register/restaurant")
                        || request.getRequestURI().equals(request.getContextPath() + "/api/v1/auth/login"));
                boolean refreshPost = HttpMethod.POST.matches(request.getMethod())
                        && request.getRequestURI().equals(request.getContextPath() + "/api/v1/auth/refresh");
                boolean logoutPost = HttpMethod.POST.matches(request.getMethod())
                        && request.getRequestURI().equals(request.getContextPath() + "/api/v1/auth/logout");
                return publicAuthPost || (bearerRequest && !refreshPost && !logoutPost);
            }))
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/register/restaurant",
                        "/api/v1/auth/login").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/auth/csrf").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/v1/auth/refresh", "/api/v1/auth/logout").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/v1/menu/categories").permitAll()
                .requestMatchers(HttpMethod.GET, "/uploads/food/**").permitAll()
                // The wildcard below also matches the literal "me" segment; keep owner menu access authenticated.
                .requestMatchers(HttpMethod.GET, "/api/v1/restaurants/me/menu").authenticated()
                .requestMatchers(HttpMethod.GET, "/api/v1/restaurants", "/api/v1/restaurants/*/menu").permitAll()
                .requestMatchers("/", "/index.html", "/app.js", "/styles.css").permitAll()
                .requestMatchers(HttpMethod.GET, "/images/signin-food-background.png").permitAll()
                .requestMatchers(HttpMethod.GET,
                    "/images/butter-chicken.jpg",
                    "/images/chicken-biryani.jpg",
                    "/images/chicken-tikka.jpg",
                    "/images/garlic-naan.jpg",
                    "/images/gulab-jamun.jpg",
                    "/images/paneer-butter-masala.jpg",
                    "/images/paneer-tikka.jpg",
                    "/images/tandoori-mushroom.jpg",
                    "/images/veg-biryani.jpg",
                    "/images/veg-spring-rolls.jpg"
                ).permitAll()
                .requestMatchers(
                    "/api/v1/health",
                    "/actuator/health",
                    "/swagger-ui/**",
                    "/swagger-ui.html",
                    "/v3/api-docs/**"
                ).permitAll()
                .anyRequest().authenticated()
            )
            .exceptionHandling(errors -> errors
                .authenticationEntryPoint(authenticationEntryPoint)
                .accessDeniedHandler(diagnosticAccessDeniedHandler))
            .httpBasic(basic -> basic.disable())
            .formLogin(form -> form.disable())
            .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
