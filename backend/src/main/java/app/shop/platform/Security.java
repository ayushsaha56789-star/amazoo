package app.shop.platform;

import jakarta.servlet.DispatcherType;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Closed by default: what a shopper may read is listed here by name, everything else is refused. The admin website has
 * rules of its own, in the staff module.
 */
@Configuration(proxyBeanMethods = false)
class Security {

    @Bean
    SecurityFilterChain shoppers(HttpSecurity http) {
        return http
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        .requestMatchers(HttpMethod.GET,
                                "/api/shop", "/api/shop/**", "/api/openapi", "/media/**", "/actuator/health/**")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/missed").permitAll()
                        .anyRequest().denyAll())
                // It belongs to no account, so no other website can do it in somebody's name.
                .csrf(c -> c.ignoringRequestMatchers("/api/shop/missed"))
                .headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives("default-src 'none'; frame-ancestors 'none'")))
                .requestCache(c -> c.disable())
                .build();
    }

    /** Staff sign in through the staff module. This empty list keeps Spring from making up a user of its own. */
    @Bean
    UserDetailsService nobody() {
        return new InMemoryUserDetailsManager();
    }
}
