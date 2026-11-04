package io.paymentkit.demo;

import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class SecurityConfig {
    @Bean BCryptPasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }
    @Bean UserDetailsService users(@Value("${demo.cashier-password}") String cashier,
                                  @Value("${demo.admin-password}") String admin, BCryptPasswordEncoder encoder) {
        if (cashier.length() < 12 || admin.length() < 12 || cashier.equals(admin))
            throw new IllegalArgumentException("Use distinct cashier and admin passwords of at least 12 characters");
        return new InMemoryUserDetailsManager(
                User.withUsername("cashier").password(encoder.encode(cashier)).roles("CASHIER").build(),
                User.withUsername("admin").password(encoder.encode(admin)).roles("CASHIER", "ADMIN").build());
    }
    @Bean SecurityFilterChain security(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(auth -> auth
                    .requestMatchers("/api/transactions/*/refund").hasRole("ADMIN")
                    .anyRequest().hasRole("CASHIER"))
                .formLogin(Customizer.withDefaults()).httpBasic(Customizer.withDefaults())
                .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(
                        "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; frame-ancestors 'none'; form-action 'self'")))
                .build();
    }
}
