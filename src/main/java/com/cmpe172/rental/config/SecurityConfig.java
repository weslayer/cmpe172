package com.cmpe172.rental.config;

import com.cmpe172.rental.dto.UserDto;
import com.cmpe172.rental.model.AuthenticatedUser;
import com.cmpe172.rental.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ServletRequest;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.expression.WebExpressionAuthorizationManager;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.web.servlet.HandlerExceptionResolver;

@Configuration
public class SecurityConfig {

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    UserDetailsService userDetailsService(UserRepository users) {
        return email -> users.findByEmail(email).orElseThrow(() -> new UsernameNotFoundException(email));
    }

    // MCP clients are programs, not browsers: any account, HTTP Basic on every request, no session cookie,
    // so there is nothing for CSRF to protect. Checked before the browser chain below.
    @Bean
    @Order(1)
    SecurityFilterChain mcpSecurityFilterChain(HttpSecurity http,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) throws Exception {
        AuthenticationEntryPoint challenge = (req, res, ex) -> {
            res.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Basic realm=\"equipment-rental\"");
            resolver.resolveException(req, res, null, ex);
        };
        return http
                .securityMatcher("/mcp")
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .httpBasic(basic -> basic.authenticationEntryPoint(challenge))
                .exceptionHandling(errors -> errors.authenticationEntryPoint(challenge))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper json,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver resolver) throws Exception {
        CookieCsrfTokenRepository csrfTokens = CookieCsrfTokenRepository.withHttpOnlyFalse();
        http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/api/home", "/api/slots", "/api/services", "/health").permitAll()
                        .requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**",
                                "/slots", "/slots/*/book", "/login", "/me/appointments", "/provider", "/assistant").permitAll()
                        .requestMatchers("/error").permitAll()
                        .requestMatchers("/metrics").hasRole("ADMIN")
                        // The mock notification service stands in for an external system; only this app may call it.
                        .requestMatchers("/mock/**").access(
                                new WebExpressionAuthorizationManager("hasIpAddress('127.0.0.1') or hasIpAddress('::1')"))
                        .requestMatchers("/api/appointments/**", "/api/assistant/**").hasRole("CUSTOMER")
                        .requestMatchers("/api/provider/**").hasRole("PROVIDER")
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .formLogin(login -> login
                        .loginPage("/login") // the SPA's page; otherwise Spring's generated login page answers GET /login
                        .loginProcessingUrl("/api/auth/login")
                        .usernameParameter("email")
                        .successHandler((req, res, auth) -> {
                            loadCsrfToken(req); // login rotates the token; send the new cookie now
                            res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            json.writeValue(res.getOutputStream(), UserDto.from((AuthenticatedUser) auth.getPrincipal()));
                        })
                        .failureHandler((req, res, ex) -> resolver.resolveException(req, res, null, ex))
                        .permitAll())
                .logout(logout -> logout
                        .logoutUrl("/api/auth/logout")
                        .logoutSuccessHandler((req, res, auth) -> {
                            // logout clears the token; hand out a fresh one so the next sign-in can post
                            csrfTokens.saveToken(csrfTokens.generateToken(req), req, res);
                            res.setStatus(HttpStatus.NO_CONTENT.value());
                        }))
                // 401/403 go through the MVC resolver so GlobalExceptionHandler writes the usual error JSON.
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((req, res, ex) -> resolver.resolveException(req, res, null, ex))
                        .accessDeniedHandler((req, res, ex) -> resolver.resolveException(req, res, null, ex)))
                // SPA-style CSRF: the browser reads the XSRF-TOKEN cookie and echoes it in X-XSRF-TOKEN.
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokens)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                        .ignoringRequestMatchers("/mock/**")) // server-to-server call, no browser session
                .addFilterAfter((req, res, chain) -> {
                    loadCsrfToken(req);
                    chain.doFilter(req, res);
                }, CsrfFilter.class);
        return http.build();
    }

    // The token is deferred; reading it is what makes the repository write the cookie.
    private static void loadCsrfToken(ServletRequest req) {
        ((CsrfToken) req.getAttribute(CsrfToken.class.getName())).getToken();
    }
}
