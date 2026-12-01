package app.shop.local;

import java.io.IOException;

import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** The laptop needs no installed PostgreSQL: it comes with the program and runs beside it. */
@Configuration(proxyBeanMethods = false)
@Profile("local")
class LocalDatabase {

    @Bean(destroyMethod = "close")
    LocalPostgres localPostgres(LocalProperties properties) throws IOException {
        return LocalPostgres.start(properties);
    }

    @Bean
    JdbcConnectionDetails localConnection(LocalPostgres postgres) {
        return new JdbcConnectionDetails() {
            @Override
            public String getUsername() {
                return LocalPostgres.USER;
            }

            @Override
            public String getPassword() {
                return "";
            }

            @Override
            public String getJdbcUrl() {
                return postgres.url();
            }
        };
    }
}
