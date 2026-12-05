package com.fastasyncworldedit.neoforge;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Permissions set by FAWE itself ({@code Subject#setPermission}, e.g. {@code /wea} toggling {@code fawe.bypass} and
 * {@code //tips} toggling {@code fawe.tips}).
 * <p>
 * NeoForge's permission API can only be read, so - like a Bukkit permission attachment - the values are kept in
 * memory per player until they log out, and take precedence over the permissions provider. As on Bukkit (FAWE's
 * plugin.yml), {@code fawe.bypass} also grants its children {@code fawe.bypass.regions} and
 * {@code fawe.limit.unlimited}.
 */
public final class NeoForgePermissionOverrides {

    /** Child permission -> parents whose value it inherits (FAWE's plugin.yml children). */
    private static final Map<String, List<String>> PARENTS = Map.of(
            "fawe.bypass.regions", List.of("fawe.bypass"),
            "fawe.limit.unlimited", List.of("fawe.bypass")
    );

    private static final Map<UUID, Map<String, Boolean>> OVERRIDES = new ConcurrentHashMap<>();

    private NeoForgePermissionOverrides() {
    }

    public static void set(UUID player, String permission, boolean value) {
        OVERRIDES.computeIfAbsent(player, k -> new ConcurrentHashMap<>()).put(permission, value);
    }

    /**
     * @return the overridden value, {@code null} if neither the permission nor one of its parents was set
     */
    @Nullable
    public static Boolean get(UUID player, String permission) {
        Map<String, Boolean> values = OVERRIDES.get(player);
        if (values == null) {
            return null;
        }
        Boolean value = values.get(permission);
        if (value != null) {
            return value;
        }
        for (String parent : parents(permission)) {
            value = values.get(parent);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    /**
     * @return permissions whose value {@code permission} inherits, e.g. {@code fawe.bypass} for
     * {@code fawe.bypass.regions}
     */
    public static List<String> parents(String permission) {
        return PARENTS.getOrDefault(permission, List.of());
    }

    public static void clear(UUID player) {
        OVERRIDES.remove(player);
    }

}
