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
                        .requestMatchers(HttpMethod.POST, "/api/shop/missed", "/api/shop/page-error").permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/shop/cart/*", "/api/shop/wishlist/*", "/api/shop/alerts/*")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/cart/*/to-wishlist", "/api/shop/wishlist/*/to-cart")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/sign-in/code", "/api/shop/sign-in", "/api/shop/sign-out")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/orders", "/api/shop/orders/*/code",
                                "/api/shop/orders/*/confirm", "/api/shop/orders/*/pay", "/api/shop/orders/*/cancel",
                                "/api/shop/orders/*/return", "/api/shop/orders/*/return/withdraw")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/complaints", "/api/shop/complaints/*/messages")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/email/code", "/api/shop/email", "/api/shop/email/remove")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/account/delete/code", "/api/shop/account/delete")
                        .permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/shop/reviews/*").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/reviews/*/photos").permitAll()
                        .requestMatchers(HttpMethod.DELETE, "/api/shop/reviews/*", "/api/shop/reviews/*/photos/*",
                                "/api/shop/cart/coupon")
                        .permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/shop/price-alerts/*").permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/shop/wishlist-share").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/sellers").permitAll()
                        .requestMatchers(HttpMethod.PUT, "/api/shop/ratings/*").permitAll()
                        .requestMatchers(HttpMethod.DELETE, "/api/shop/ratings/*").permitAll()
                        .anyRequest().denyAll())
                // A missed search, and a failure a page tells of, belong to no account. A change of the cart, the
                // wishlist or the alerts, signing in or out, placing, confirming, paying for or cancelling an order,
                // sending things back, making a complaint or writing to it, adding or removing an email address,
                // deleting an account, writing, changing or deleting a review, applying to sell on the shop, and
                // rating a seller, is
                // JSON, or the photo of a review as it is, which a browser only sends to another website after asking
                // that website first, and we never say yes; a form or plain text is turned away unread (415). The
                // cookies of shoppers are SameSite=Lax besides. So no other website can do any of it in somebody's
                // name, nor sign somebody in to an account of its own choosing.
                .csrf(c -> c.ignoringRequestMatchers("/api/shop/missed", "/api/shop/cart/*", "/api/shop/wishlist/*",
                        "/api/shop/cart/*/to-wishlist", "/api/shop/wishlist/*/to-cart", "/api/shop/alerts/*",
                        "/api/shop/sign-in/code", "/api/shop/sign-in", "/api/shop/sign-out", "/api/shop/orders",
                        "/api/shop/orders/*/code", "/api/shop/orders/*/confirm", "/api/shop/orders/*/pay",
                        "/api/shop/orders/*/cancel", "/api/shop/orders/*/return", "/api/shop/orders/*/return/withdraw",
                        "/api/shop/complaints", "/api/shop/complaints/*/messages", "/api/shop/email/code",
                        "/api/shop/email", "/api/shop/email/remove", "/api/shop/account/delete/code",
                        "/api/shop/account/delete", "/api/shop/page-error", "/api/shop/reviews/*",
                        "/api/shop/reviews/*/photos", "/api/shop/reviews/*/photos/*", "/api/shop/price-alerts/*",
                        "/api/shop/wishlist-share", "/api/shop/sellers", "/api/shop/ratings/*"))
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
