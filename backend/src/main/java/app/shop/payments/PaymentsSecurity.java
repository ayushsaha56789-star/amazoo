package app.shop.payments;

import jakarta.servlet.DispatcherType;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

/**
 * The safety rules of what comes to the shop from a payment gateway: Razorpay's webhook, which is signed with a secret
 * of its own, and the pretend gateway's page, which is there only while the shop pretends and moves no money. Neither
 * knows a shopper's cookies, so neither has the shop's token against other websites; nothing else is allowed here.
 */
@Configuration(proxyBeanMethods = false)
class PaymentsSecurity {

    /** The pretend page's own style and its forms to itself; nothing else, and never in a frame. */
    static final String POLICY = "default-src 'none'; style-src " + PretendPage.STYLE_HASH
            + "; form-action 'self'; frame-ancestors 'none'; base-uri 'none'";

    @Bean
    @Order(2)
    SecurityFilterChain fromGateways(HttpSecurity http) {
        return http
                .securityMatcher("/api/shop/payments/**")
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/payments/razorpay").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/shop/payments/pretend/*").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/shop/payments/pretend/*").permitAll()
                        .anyRequest().denyAll())
                // the webhook proves itself with its signature; the pretend page's links are numbers nobody can guess,
                // and it moves no money
                .csrf(c -> c.disable())
                .securityContext(c -> c.securityContextRepository(new RequestAttributeSecurityContextRepository()))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .headers(h -> h
                        .contentSecurityPolicy(c -> c.policyDirectives(POLICY))
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.NO_REFERRER)))
                .requestCache(c -> c.disable())
                .build();
    }
}
