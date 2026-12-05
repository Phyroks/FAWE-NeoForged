package com.fastasyncworldedit.neoforge;

import com.sk89q.worldedit.neoforge.NeoForgePermissionsProvider;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import net.luckperms.api.cacheddata.CachedPermissionData;
import net.luckperms.api.model.user.User;
import net.luckperms.api.query.QueryOptions;
import net.luckperms.api.util.Tristate;
import net.minecraft.server.level.ServerPlayer;

import javax.annotation.Nullable;

/**
 * Permissions from LuckPerms, used when the LuckPerms mod is installed (only then is this class loaded).
 * <p>
 * Uses LuckPerms' API directly instead of NeoForge's PermissionAPI: the latter only answers for nodes registered in
 * advance, while WorldEdit checks many permissions built at runtime (e.g. {@code fawe.limit.<name>}). LuckPerms
 * resolves any string, wildcards included ({@code worldedit.*}).
 * <p>
 * A permission LuckPerms does not set falls back to the vanilla rules (operators have every permission), like
 * {@code default: op} in FAWE's Bukkit plugin.yml. So operators keep working without any setup, players without
 * operator status get exactly what LuckPerms grants, and an explicit {@code false} also denies operators.
 */
public final class LuckPermsPermissionsProvider implements NeoForgePermissionsProvider {

    private final NeoForgePermissionsProvider fallback;

    public LuckPermsPermissionsProvider(NeoForgePermissionsProvider fallback) {
        this.fallback = fallback;
    }

    @Override
    public boolean hasPermission(ServerPlayer player, String permission) {
        CachedPermissionData data = permissionData(player);
        if (data != null) {
            Tristate result = data.checkPermission(permission);
            // As in FAWE's plugin.yml, e.g. fawe.bypass grants fawe.bypass.regions
            for (String parent : NeoForgePermissionOverrides.parents(permission)) {
                if (result != Tristate.UNDEFINED) {
                    break;
                }
                result = data.checkPermission(parent);
            }
            if (result != Tristate.UNDEFINED) {
                return result.asBoolean();
            }
        }
        return fallback.hasPermission(player, permission);
    }

    @Nullable
    private static CachedPermissionData permissionData(ServerPlayer player) {
        LuckPerms luckPerms;
        try {
            luckPerms = LuckPermsProvider.get();
        } catch (IllegalStateException e) {
            return null; // LuckPerms not started yet
        }
        // Loaded by LuckPerms while the player is online
        User user = luckPerms.getUserManager().getUser(player.getUUID());
        if (user == null) {
            return null;
        }
        QueryOptions queryOptions = luckPerms.getContextManager().getQueryOptions(user)
                .orElseGet(() -> luckPerms.getContextManager().getStaticQueryOptions());
        return user.getCachedData().getPermissionData(queryOptions);
    }

    @Override
    public void registerPermission(String permission) {
        // LuckPerms needs no registration
    }

}
