package dev.growth.config.common;

import jakarta.servlet.DispatcherType;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

import java.util.Map;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ConfigSecurity.Accounts.class)
public class ConfigSecurity {
    @ConfigurationProperties("config.auth")
    public record Accounts(Map<String, String> users) { }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    InMemoryUserDetailsManager configUsers(Accounts accounts) {
        Map<String, String> users = accounts.users() == null ? Map.of() : accounts.users();
        return new InMemoryUserDetailsManager(users.entrySet().stream().map(entry -> {
            String name = entry.getKey();
            String hash = entry.getValue();
            if (!name.matches("[a-z0-9][a-z0-9_-]{0,63}") || hash == null
                    || !hash.matches("\\$2[aby]\\$(1[0-4])\\$[./A-Za-z0-9]{53}")) {
                throw new IllegalArgumentException("config.auth.users must map lowercase account IDs to BCrypt hashes (cost 10–14)");
            }
            return User.withUsername(name).password(hash).roles("CONFIG_USER").build();
        }).toList());
    }

    @Bean
    SecurityFilterChain configSecurityFilterChain(HttpSecurity http) throws Exception {
        return http.authorizeHttpRequests(requests -> requests
                        .dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR).permitAll()
                        // 探活匿名可访问；指标（Prometheus 抓取）需要认证，不向匿名暴露
                        .requestMatchers("/actuator/health").permitAll()
                        .requestMatchers("/actuator/prometheus").authenticated()
                        .requestMatchers("/api/configs", "/api/configs/**").authenticated()
                        .anyRequest().denyAll())
                .httpBasic(Customizer.withDefaults())
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // Basic credentials may be sent automatically by browsers. Keep CSRF protection for POST.
                .build();
    }
}
