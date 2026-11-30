package io.paymentkit.demo;

import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.http.HttpMethod;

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
    @Bean SecurityFilterChain security(HttpSecurity http, @Value("${ecpay.enabled:false}") boolean online) throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        var ecpayNotify = paths.matcher(HttpMethod.POST, OnlineCheckoutController.NOTIFY);
        String formActions = online ? "'self' " + EcpayGateway.ORIGIN : "'self'";
        if (online) http.csrf(csrf -> csrf.ignoringRequestMatchers(ecpayNotify));

        return http.authorizeHttpRequests(auth -> {
                    if (online) auth.requestMatchers(ecpayNotify, paths.matcher(HttpMethod.GET, "/checkout/{id}"),
                            paths.matcher(HttpMethod.GET, "/style.css")).permitAll();
                    auth.requestMatchers("/api/transactions/*/refund").hasRole("ADMIN")
                            .anyRequest().hasRole("CASHIER");
                })
                .formLogin(Customizer.withDefaults()).httpBasic(Customizer.withDefaults())
                .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(
                        "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self'; connect-src 'self'; frame-ancestors 'none'; form-action " + formActions)))
                .build();
    }
}
