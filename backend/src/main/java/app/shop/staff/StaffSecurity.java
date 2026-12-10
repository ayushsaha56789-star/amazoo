package app.shop.staff;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import app.shop.staff.Tickets.Ticket;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.json.JsonMapper;

/**
 * The admin website. Only who has done both steps gets in, and every kind of change needs its own work. Reading is open
 * to all the staff, except the accounts of the staff and the log, which only owners see, the orders, with the
 * names, numbers and addresses of shoppers on them, which only who packs them sees, and the complaints and the
 * reviews, which only who answers shoppers sees. A seller signs in on the same website, but is no member of the staff:
 * a seller's account reads only its own seller page, under /api/seller, and nothing under /api/admin. The applications
 * of sellers, with their bank details, are for owners only.
 */
@Configuration(proxyBeanMethods = false)
class StaffSecurity {

    /** Who works for the shop, whatever on: every account but a seller's. */
    private static final String STAFF = "STAFF";

    @Bean
    @Order(1)
    SecurityFilterChain staff(HttpSecurity http, Tickets tickets, Accounts accounts, JsonMapper json) {
        return http
                .securityMatcher("/api/staff/**", "/api/admin/**", "/api/seller/**")
                .authorizeHttpRequests(a -> a
                        .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC).permitAll()
                        // the steps of signing in check by themselves how far somebody has come
                        .requestMatchers(HttpMethod.GET, "/api/staff/me").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/staff/sign-in", "/api/staff/code", "/api/staff/phone",
                                "/api/staff/phone/confirm", "/api/staff/first", "/api/staff/invitation",
                                "/api/staff/invitation/accept", "/api/staff/sample", "/api/staff/sign-out").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/staff/password", "/api/staff/spares").authenticated()
                        .requestMatchers("/api/admin/staff/**", "/api/admin/log/**", "/api/admin/shop-details",
                                "/api/admin/shop-details/**", "/api/admin/problems", "/api/admin/problems/**",
                                "/api/admin/delivery-areas", "/api/admin/delivery-areas/**", "/api/admin/sellers",
                                "/api/admin/sellers/**", "/api/admin/payouts/rates", "/api/admin/payouts/rates/**")
                        .hasRole("OWNER")
                        // a seller's own page
                        .requestMatchers("/api/seller/**").hasRole("SELLER")
                        // the invoice is a paper for the accounts too
                        .requestMatchers(HttpMethod.GET, "/api/admin/orders/*/invoice").hasAnyRole("PACKING", "MONEY")
                        .requestMatchers("/api/admin/orders", "/api/admin/orders/**").hasRole("PACKING")
                        // returns: who packs takes them back, who looks after the money sends it and sees where it goes
                        .requestMatchers(HttpMethod.POST, "/api/admin/returns/*/details", "/api/admin/returns/*/refunded")
                        .hasRole("MONEY")
                        .requestMatchers(HttpMethod.POST, "/api/admin/returns/**").hasRole("PACKING")
                        .requestMatchers("/api/admin/returns", "/api/admin/returns/**").hasAnyRole("PACKING", "MONEY")
                        // the couriers' cash, matched with the parcels: only who looks after the money
                        .requestMatchers("/api/admin/cash", "/api/admin/cash/**").hasRole("MONEY")
                        // the money paid online, matched with the gateway, and refunds that need a person: the same
                        .requestMatchers("/api/admin/payments", "/api/admin/payments/**").hasRole("MONEY")
                        // what the shop pays other sellers, with their bank accounts
                        .requestMatchers("/api/admin/payouts", "/api/admin/payouts/**").hasRole("MONEY")
                        // complaints, with what shoppers wrote and the texts that went to their phones
                        .requestMatchers("/api/admin/complaints", "/api/admin/complaints/**").hasRole("ANSWERS")
                        // reviews, read before they show (a hidden one may hold a phone number), and the shop's answers
                        .requestMatchers("/api/admin/reviews", "/api/admin/reviews/**").hasRole("ANSWERS")
                        .requestMatchers(HttpMethod.GET, "/api/admin/**").hasRole(STAFF)
                        .requestMatchers("/api/admin/prices/**", "/api/admin/products/*/state", "/api/admin/coupons",
                                "/api/admin/coupons/**").hasRole("PRICES")
                        .requestMatchers("/api/admin/products/**", "/api/admin/departments/**", "/api/admin/stock/**",
                                "/api/admin/words/**", "/api/admin/searches/**").hasRole("PRODUCTS")
                        .anyRequest().denyAll())
                // the pages send the token of the cookie back in a header, which no other website can do
                .csrf(c -> c.spa().csrfTokenRepository(tickets.csrf()))
                .addFilterBefore(new TicketFilter(tickets, accounts), AuthorizationFilter.class)
                .securityContext(c -> c.securityContextRepository(new RequestAttributeSecurityContextRepository()))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.NEVER))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((request, response, x) -> problem(json, response, HttpStatus.UNAUTHORIZED,
                                "Please sign in."))
                        .accessDeniedHandler((request, response, x) -> problem(json, response, HttpStatus.FORBIDDEN,
                                x instanceof CsrfException ? "Please load the page again." : "Your account may not do this.")))
                .headers(h -> h.contentSecurityPolicy(c -> c.policyDirectives("default-src 'none'; frame-ancestors 'none'")))
                .requestCache(c -> c.disable())
                .build();
    }

    private static void problem(JsonMapper json, HttpServletResponse response, HttpStatus status, String detail)
            throws IOException {
        var body = new LinkedHashMap<String, Object>();
        body.put("type", "about:blank");
        body.put("title", status.getReasonPhrase());
        body.put("status", status.value());
        body.put("detail", detail);
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        json.writeValue(response.getOutputStream(), body);
    }

    /** Checks the ticket of every request against the account as it is now: switched off or a new password ends it. */
    private static final class TicketFilter extends OncePerRequestFilter {

        private final Tickets tickets;
        private final Accounts accounts;

        TicketFilter(Tickets tickets, Accounts accounts) {
            this.tickets = tickets;
            this.accounts = accounts;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            tickets.read(request).filter(Ticket::whole)
                    .flatMap(t -> accounts.find(t.id()).filter(a -> a.active() && a.stamp().equals(t.stamp())))
                    .ifPresent(a -> {
                        var person = a.person();
                        // an owner does every work of the shop, but is no seller
                        var work = person.roles().contains(Role.OWNER) ? EnumSet.complementOf(EnumSet.of(Role.SELLER))
                                : person.roles();
                        var authorities = new ArrayList<SimpleGrantedAuthority>();
                        work.forEach(r -> authorities.add(new SimpleGrantedAuthority("ROLE_" + r.name())));
                        if (!SellerAccounts.seller(person.roles())) {
                            authorities.add(new SimpleGrantedAuthority("ROLE_" + STAFF));
                        }
                        var holder = SecurityContextHolder.getContextHolderStrategy();
                        var context = holder.createEmptyContext();
                        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(person, null, authorities));
                        holder.setContext(context);
                    });
            chain.doFilter(request, response);
        }
    }
}
