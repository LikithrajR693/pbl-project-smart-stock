package com.smartstock.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.EnumSet;

import static org.springframework.http.HttpStatus.FORBIDDEN;

@Service
public class StoreAccessService {

    private final JdbcClient jdbc;

    public StoreAccessService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Access require(long storeId, StoreRole minimumRole) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof StorePrincipal principal)) {
            throw new ResponseStatusException(FORBIDDEN, "Sign in to access this store");
        }

        String roleName = jdbc.sql("""
                        SELECT su.role
                        FROM store_users su
                        JOIN stores s ON s.id = su.store_id AND s.is_active = 1
                        WHERE su.store_id = :storeId
                          AND su.user_id = :userId
                          AND su.is_active = 1
                        """)
                .param("storeId", storeId)
                .param("userId", principal.id())
                .query(String.class)
                .optional()
                .orElseThrow(() -> new ResponseStatusException(FORBIDDEN, "You do not have access to this store"));
        StoreRole role = StoreRole.valueOf(roleName);

        if (!role.isAtLeast(minimumRole)) {
            throw new ResponseStatusException(FORBIDDEN, "Your store role does not allow this action");
        }
        return new Access(principal.id(), principal.fullName(), role);
    }

    public record Access(long userId, String fullName, StoreRole role) {
        public boolean canViewCosts() {
            return role != StoreRole.CASHIER;
        }

        public boolean isOwner() {
            return role == StoreRole.OWNER;
        }

        public boolean canManage() {
            return EnumSet.of(StoreRole.OWNER, StoreRole.MANAGER).contains(role);
        }
    }
}
