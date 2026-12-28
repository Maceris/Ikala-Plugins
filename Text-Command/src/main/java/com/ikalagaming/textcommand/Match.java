package com.ikalagaming.textcommand;

import lombok.NonNull;

/**
 * Something found in a text.
 *
 * @param what What.
 * @param end Where it ends.
 * @param cost How unlikely it is. Each word costs a little, so that few long ones win over many
 *     short ones.
 * @param <T> What was looked for.
 */
record Match<T>(@NonNull T what, int end, int cost) {}
