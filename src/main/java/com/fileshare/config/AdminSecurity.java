package com.fileshare.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;

@Configuration
public class AdminSecurity {
    @Bean
    SecurityFilterChain adminFilterChain(HttpSecurity http,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secureCookies) throws Exception {
        if (secureCookies) http.redirectToHttps(Customizer.withDefaults());
        return http
                .securityMatcher("/admin", "/admin/**")
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/admin/login", "/admin/csrf").permitAll()
                        .anyRequest().hasRole("ADMIN"))
                .formLogin(form -> form.loginPage("/admin/login").loginProcessingUrl("/admin/login")
                        .defaultSuccessUrl("/admin", true)
                        .failureUrl("/admin/login?error").permitAll())
                .logout(logout -> logout.logoutUrl("/admin/logout").logoutSuccessUrl("/admin/login"))
                .requestCache(cache -> cache.disable())
                .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(
                        "default-src 'none'; script-src 'self'; style-src 'self'; connect-src 'self'; "
                                + "base-uri 'none'; form-action 'self'; frame-ancestors 'none'")))
                .addFilterBefore(new LoginThrottle(), UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    @Bean
    Pbkdf2PasswordEncoder adminPasswordEncoder() {
        return new Pbkdf2PasswordEncoder("", 16, 600_000,
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
    }

    @Bean
    UserDetailsService admins(@Value("${ADMIN_USERNAME:}") String username,
                              @Value("${ADMIN_PASSWORD_HASH:}") String hash) {
        return candidate -> {
            if (username.isBlank() || !hash.matches("[0-9a-fA-F]{96}") || !username.equals(candidate)) {
                throw new UsernameNotFoundException("Invalid admin credentials");
            }
            return User.withUsername(username).password(hash).roles("ADMIN").build();
        };
    }

    private static class LoginThrottle extends OncePerRequestFilter {
        private static final int CAPACITY = 6;
        private static final long REFILL_INTERVAL = Duration.ofSeconds(10).toNanos();
        private long lastRefill = System.nanoTime();
        private int permits = CAPACITY;

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if ("POST".equals(request.getMethod()) && "/admin/login".equals(request.getServletPath()) && !acquire()) {
                response.setStatus(429);
                response.setHeader("Retry-After", "10");
                response.setContentType("text/plain;charset=UTF-8");
                response.getWriter().write("Too many login attempts. Try again shortly.");
                return;
            }
            chain.doFilter(request, response);
        }

        private synchronized boolean acquire() {
            long elapsed = (System.nanoTime() - lastRefill) / REFILL_INTERVAL;
            if (elapsed > 0) {
                permits = (int) Math.min(CAPACITY, permits + elapsed);
                lastRefill += elapsed * REFILL_INTERVAL;
            }
            if (permits == 0) return false;
            permits--;
            return true;
        }
    }
}
