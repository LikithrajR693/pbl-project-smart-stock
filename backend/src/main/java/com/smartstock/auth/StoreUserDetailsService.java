package com.smartstock.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

@Service
public class StoreUserDetailsService implements UserDetailsService {

    private final JdbcClient jdbc;

    public StoreUserDetailsService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        return jdbc.sql("""
                        SELECT id, email, password_hash, full_name
                        FROM users
                        WHERE email = :email AND is_active = 1
                        """)
                .param("email", email.trim().toLowerCase())
                .query((rs, row) -> new StorePrincipal(
                        rs.getLong("id"),
                        rs.getString("email"),
                        rs.getString("password_hash"),
                        rs.getString("full_name")))
                .optional()
                .orElseThrow(() -> new UsernameNotFoundException("Invalid email or password"));
    }
}
