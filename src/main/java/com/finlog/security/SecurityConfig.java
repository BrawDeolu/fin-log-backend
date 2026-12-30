package com.finlog.security;

import com.finlog.config.FinLogProperties;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@EnableWebSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final FinLogProperties properties;

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
        http.cors(Customizer.withDefaults())
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST,
                                "/auth/register",
                                "/auth/login",
                                "/auth/google",
                                "/auth/refresh",
                                "/auth/logout",
                                "/auth/confirm-email",
                                "/auth/resend-confirmation",
                                "/auth/email-code/send",
                                "/auth/email-code/verify",
                                "/auth/password/forgot",
                                "/auth/password/reset")
                        .permitAll()
                        // Profile photos load in <img> tags, which can't send a Bearer header.
                        .requestMatchers(HttpMethod.GET, "/avatars/*")
                        .permitAll()
                        // Liveness/DB check used by the deploy pipeline and uptime monitors.
                        .requestMatchers(HttpMethod.GET, "/install/status")
                        .permitAll()
                        // Spring forwards unhandled errors to /error; blocking it turns every
                        // 400/404/500 into a misleading 401.
                        .requestMatchers("/error")
                        .permitAll()
                        // Usage events from the landing page and the app; a token is optional.
                        .requestMatchers(HttpMethod.POST, "/events")
                        .permitAll()
                        // The landing page's newsletter form, and Kit's signed webhook.
                        .requestMatchers(HttpMethod.POST, "/newsletter/subscribe", "/webhooks/kit")
                        .permitAll()
                        // Reminder unsubscribe links carry their own signature.
                        .requestMatchers("/reminders/unsubscribe")
                        .permitAll()
                        // The MCP connector: assistants authenticate with their own tokens, which the
                        // MCP controllers check themselves (they must answer with WWW-Authenticate headers).
                        .requestMatchers("/mcp", "/oauth/**", "/.well-known/**")
                        .permitAll()
                        // Dashboard: viewers read, only admins change anything.
                        .requestMatchers(HttpMethod.GET, "/admin/**")
                        .hasAnyRole("VIEWER", "ADMIN")
                        .requestMatchers("/admin/**")
                        .hasRole("ADMIN")
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint(
                                (req, res, ex) -> res.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized"))
                        .accessDeniedHandler((req, res, ex) -> {
                            res.setStatus(HttpServletResponse.SC_FORBIDDEN);
                            res.setContentType("application/json");
                            res.setCharacterEncoding("UTF-8");
                            res.getWriter().write("{\"error\":\"You don't have access to this.\"}");
                        }))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /**
     * Browser access for the frontend (and extension) origins. Auth is a Bearer header, not
     * cookies, so credentials aren't allowed.
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration config = new CorsConfiguration();
        List<String> origins = properties.cors() == null || properties.cors().allowedOrigins() == null
                ? List.of()
                : properties.cors().allowedOrigins().stream().map(String::trim).filter(o -> !o.isEmpty()).toList();
        config.setAllowedOriginPatterns(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type"));
        config.setAllowCredentials(false);
        config.setMaxAge(Duration.ofHours(1));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
