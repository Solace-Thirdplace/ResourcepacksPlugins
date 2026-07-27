package de.themoep.resourcepacksplugin.velocity.listeners;

/*
 * ResourcepacksPlugins - velocity
 * Copyright (C) 2020 Max Lee aka Phoenix616 (mail@moep.tv)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

import com.google.common.collect.*;
import com.velocitypowered.api.event.AwaitingEventExecutor;
import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.PostOrder;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.PlayerResourcePackStatusEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.configuration.PlayerConfigurationEvent;
import com.velocitypowered.api.event.player.configuration.PlayerFinishConfigurationEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.player.ResourcePackInfo;
import de.themoep.resourcepacksplugin.core.ResourcePack;
import de.themoep.resourcepacksplugin.velocity.VelocityResourcepacks;
import org.checkerframework.checker.nullness.qual.Nullable;

import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * Created by Phoenix616 on 14.05.2015.
 */
public class ServerSwitchListener {

    private final VelocityResourcepacks plugin;

    private final Multimap<UUID, UUID> alreadyAppliedPacks = Multimaps.newSetMultimap(new ConcurrentHashMap<>(), ConcurrentHashMap::newKeySet);
    private final Table<UUID, UUID, CompletableFuture<Boolean>> playersLoadingPacks = Tables.synchronizedTable(HashBasedTable.create());

    public ServerSwitchListener(VelocityResourcepacks plugin) {
        this.plugin = plugin;

        try {
            plugin.getProxy().getEventManager().register(plugin, PlayerConfigurationEvent.class, new AwaitingEventExecutor<>() {
                @Override
                public @Nullable EventTask executeAsync(PlayerConfigurationEvent event) {
                    return onConfigPhase(event.player());
                }
            });
        } catch (NoClassDefFoundError e1) {
            try {
                plugin.getProxy().getEventManager().register(plugin, PlayerFinishConfigurationEvent.class, new AwaitingEventExecutor<>() {
                    @Override
                    public @Nullable EventTask executeAsync(PlayerFinishConfigurationEvent event) {
                        return onConfigPhase(event.player());
                    }
                });
            } catch (NoClassDefFoundError e2) {
                plugin.getPluginLogger().log(Level.WARNING, "Configuration phase API is not available, resource packs will only be sent after login! Update Velocity if you want support for it.");
                plugin.getPluginLogger().log(Level.WARNING, "PlayerConfigurationEvent error:", e1);
                plugin.getPluginLogger().log(Level.WARNING, "PlayerFinishConfigurationEvent error:", e2);
            }
        }
    }

    public EventTask onConfigPhase(Player player) {
        if (plugin.isEnabled()) {
            final UUID playerId = player.getUniqueId();
            plugin.unsetBackend(playerId);

            // The client discards all server resource packs whenever it (re)enters
            // the configuration phase (they are per-session client-side), and
            // Velocity restores at most the first previously applied pack — so any
            // pack state remembered from before this phase is stale. Forget it so
            // the full assignment is re-sent during every configuration phase
            // instead of being skipped as already applied.
            alreadyAppliedPacks.removeAll(playerId);
            plugin.getUserManager().clearAppliedUserPacks(playerId);
            // Velocity clears its own per-player applied-pack tracking slightly
            // AFTER this event fires (in its backend config handler), and
            // sendResourcePackOffer throws "Cannot apply a resource pack already
            // applied" while a pack is still tracked — which would make the
            // re-send silently fail. Clear its state ourselves; it is the same
            // reset Velocity is about to perform anyway.
            clearVelocityAppliedPacks(player);

            long sendDelay = -1;
            String serverName = plugin.getCurrentServerTracker().getCurrentServer(player);
            if (serverName != null) {
                sendDelay = plugin.getPackManager().getAssignment(serverName).getSendDelay();
            }
            if (sendDelay < 0) {
                sendDelay = plugin.getPackManager().getGlobalAssignment().getSendDelay();
            }

            if (sendDelay <= 0) {
                Set<ResourcePack> packs = calculatePack(playerId);
                if (!packs.isEmpty()) {
                    CompletableFuture<Boolean> lockFuture = CompletableFuture.completedFuture(true);
                    for (ResourcePack pack : packs) {
                        if (hasPack(player, pack)) {
                            plugin.logDebug("Player " + player.getUsername() + " already has the pack " + pack.getUuid() + " applied");
                        } else {
                            CompletableFuture<Boolean> future = new CompletableFuture<>();
                            future.whenComplete((success, throwable) -> {
                                if (success) {
                                    plugin.logDebug("Successfully sent pack " + pack.getUuid() + " to " + player.getUsername());
                                } else {
                                    plugin.logDebug("Failed to send pack " + pack.getUuid() + " to " + player.getUsername());
                                }
                            });
                            playersLoadingPacks.put(playerId, pack.getUuid(), future);
                            lockFuture = lockFuture.thenCombine(future, (a, b) -> a && b);
                        }
                    }
                    String playerName = player.getUsername();
                    // Never hold the configuration phase forever: if some response
                    // goes missing (rejected send, odd client), give up after a
                    // grace period and let the post-switch reconcile retry.
                    lockFuture.completeOnTimeout(false, 30, TimeUnit.SECONDS);
                    return EventTask.resumeWhenComplete(lockFuture.thenAccept(success -> {
                        alreadyAppliedPacks.removeAll(playerId);
                        if (success) {
                            plugin.logDebug("Allowing Configuration phase to continue for " + playerName);
                        } else {
                            // Forget the claimed pack state so the reconcile in
                            // ServerPostConnectEvent re-sends instead of trusting it.
                            plugin.getUserManager().clearAppliedUserPacks(playerId);
                            plugin.logDebug("Allowing Configuration phase even through we failed to send all packs to " + playerName);
                        }
                    }));
                }
            }
        }
        return null;
    }

    private static boolean velocityPackStateClearBroken = false;

    /**
     * Reset Velocity's internal per-player applied-resource-pack tracking. Its
     * backend config handler performs this exact reset itself, but only after
     * the configuration events have fired — too late for re-sends done from
     * them. Uses reflection on ConnectedPlayer#resourcePackHandler() as there
     * is no API for it; fails soft (the 30s hold timeout covers the fallout).
     */
    private void clearVelocityAppliedPacks(Player player) {
        if (velocityPackStateClearBroken) {
            return;
        }
        try {
            Object handler = player.getClass().getMethod("resourcePackHandler").invoke(player);
            java.lang.reflect.Method clear = handler.getClass().getMethod("clearAppliedResourcePacks");
            clear.setAccessible(true);
            clear.invoke(handler);
        } catch (Throwable t) {
            velocityPackStateClearBroken = true;
            plugin.getPluginLogger().log(Level.WARNING, "Could not reset Velocity's applied resource pack state"
                    + " — re-sends during the configuration phase may be rejected on this Velocity version", t);
        }
    }

    private boolean hasPack(Player player, ResourcePack pack) {
        if (alreadyAppliedPacks.containsEntry(player.getUniqueId(), pack.getUuid())) {
            return true;
        }

        for (ResourcePackInfo resourcePack : player.getAppliedResourcePacks()) {
            if (resourcePack.getId().equals(pack.getUuid()) && resourcePack.getUrl().equals(pack.getUrl())) {
                return true;
            }
        }
        return false;
    }

    @Subscribe
    public void onPlayerDisconnect(DisconnectEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        alreadyAppliedPacks.removeAll(playerId);
        Map<UUID, CompletableFuture<Boolean>> futures = playersLoadingPacks.rowMap().remove(playerId);
        if (futures != null) {
            for (CompletableFuture<Boolean> future : futures.values()) {
                future.complete(false);
            }
        }
    }

    @Subscribe(order = PostOrder.FIRST)
    public void onPackStatusFirst(PlayerResourcePackStatusEvent event) {
        if (!event.getStatus().isIntermediate() && event.getPackId() != null) {
            alreadyAppliedPacks.put(event.getPlayer().getUniqueId(), event.getPackId());
        }
    }

    @Subscribe(order = PostOrder.LAST)
    public void onPackStatusLast(PlayerResourcePackStatusEvent event) {
        if (!event.getStatus().isIntermediate()) {
            CompletableFuture<Boolean> future = playersLoadingPacks.remove(event.getPlayer().getUniqueId(), event.getPackId());
            if (future != null) {
                future.complete(event.getStatus() == PlayerResourcePackStatusEvent.Status.SUCCESSFUL);
            }
        }
    }

    @Subscribe
    public void onServerSwitch(ServerPostConnectEvent event) {
        if (plugin.isEnabled()) {
            final UUID playerId = event.getPlayer().getUniqueId();
            plugin.unsetBackend(playerId);

            if (event.getPreviousServer() != null) {
                // If we already were on a server previously send the existing packs
                plugin.sendPackInfo(playerId);
            }

            long sendDelay = -1;
            String serverName = plugin.getCurrentServerTracker().getCurrentServer(event.getPlayer());
            if (serverName != null) {
                sendDelay = plugin.getPackManager().getAssignment(serverName).getSendDelay();
            }
            if (sendDelay < 0) {
                sendDelay = plugin.getPackManager().getGlobalAssignment().getSendDelay();
            }

            if (sendDelay > 0) {
                plugin.getProxy().getScheduler().buildTask(plugin, () -> calculatePack(playerId)).delay(sendDelay * 50, TimeUnit.MILLISECONDS).schedule();
            } else {
                // Always reconcile after the switch completes: the configuration
                // phase send may have used the pre-switch server's assignment (the
                // current-server tracker can still point at the old server while
                // reconfiguring). applyPack diffs against what the config phase
                // already applied, so this is a no-op when that matched the target
                // server and only fixes up the difference when it didn't.
                calculatePack(playerId);
            }
        }
    }

    private Set<ResourcePack> calculatePack(UUID playerId) {
        if (plugin.hasBackend(playerId)) {
            plugin.logDebug("Player " + playerId + " has backend pack, not attempting to send a new one.");
            return Collections.emptySet();
        }
        if (!plugin.isAuthenticated(playerId)) {
            plugin.logDebug("Player " + playerId + " is not authenticated, not attempting to send a pack yet.");
            return Collections.emptySet();
        }
        Optional<Player> player = plugin.getProxy().getPlayer(playerId);
        if (player.isPresent()) {
            Player p = player.get();
            String serverName = plugin.getCurrentServerTracker().getCurrentServer(p);
            return plugin.getPackManager().applyPack(plugin.getPlayer(p), serverName);
        }
        return Collections.emptySet();
    }
}
