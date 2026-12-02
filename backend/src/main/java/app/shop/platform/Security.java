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
                        .requestMatchers(HttpMethod.PUT, "/api/shop/cart/*", "/api/shop/wishlist/*").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/cart/*/to-wishlist", "/api/shop/wishlist/*/to-cart")
                        .permitAll()
                        .anyRequest().denyAll())
                // A missed search belongs to no account. A change of the cart or the wishlist is JSON, which a browser
                // only sends to another website after asking that website first, and we never say yes; the cookie of
                // the guest is SameSite=Lax besides. So no other website can do either in somebody's name.
                .csrf(c -> c.ignoringRequestMatchers("/api/shop/missed", "/api/shop/cart/*", "/api/shop/wishlist/*",
                        "/api/shop/cart/*/to-wishlist", "/api/shop/wishlist/*/to-cart"))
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
