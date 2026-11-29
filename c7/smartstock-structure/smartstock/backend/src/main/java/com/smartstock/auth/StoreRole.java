package com.smartstock.auth;

/**
 * A user's role inside ONE store (stored in store_users.role).
 * Roles are per store: the same person can be OWNER of one shop and have no
 * access at all to another.
 *
 * The names must match the MySQL ENUM('OWNER','MANAGER','CASHIER') exactly.
 */
public enum StoreRole {

    CASHIER(1),   // billing / selling only
    MANAGER(2),   // day-to-day operations, can view staff
    OWNER(3);     // everything, including managing staff

    private final int level;

    StoreRole(int level) {
        this.level = level;
    }

    /** True if this role has at least the same authority as {@code minimum}. */
    public boolean isAtLeast(StoreRole minimum) {
        return this.level >= minimum.level;
    }
}
