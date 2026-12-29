package com.ikalagaming.rpg.server;

import lombok.NonNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Who has ever joined over a network. They are in the save, so that everyone who comes back gets
 * their characters.
 *
 * @param all The accounts, in the order they were made.
 */
record Accounts(@NonNull List<Account> all) {

    /** Nobody. */
    static final Accounts NONE = new Accounts(List.of());

    /** Makes the list unchangeable. */
    Accounts {
        all = List.copyOf(all);
    }

    /**
     * Someone who joined.
     *
     * @param player The player's ID, which is also what others call them.
     * @param key Their public key as Base64 text, which tells them apart from everyone else.
     */
    record Account(@NonNull String player, @NonNull String key) {}

    /**
     * These and one more.
     *
     * @param account The account.
     * @return All of them.
     */
    Accounts with(@NonNull Account account) {
        final List<Account> out = new ArrayList<>(all);
        out.add(account);
        return new Accounts(out);
    }
}
