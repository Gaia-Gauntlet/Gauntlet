package com.gaiagauntlet.gauntlet.core.orchestrator.handlers;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import javax.annotation.Nullable;

import com.gaiagauntlet.gauntlet.core.GauntletUtils;
import com.gaiagauntlet.gauntlet.core.admin.GaiaLog;
import com.gaiagauntlet.gauntlet.core.games.interfaces.UiGamePlugin;
import com.gaiagauntlet.gauntlet.core.games.registries.GameRegistry;
import com.gaiagauntlet.gauntlet.core.hud.events.HudEvent;
import com.gaiagauntlet.gauntlet.core.hud.huds.GauntletHud;
import com.gaiagauntlet.gauntlet.core.hud.huds.SessionHud;
import com.gaiagauntlet.gauntlet.core.hud.interfaces.HudElement;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

public class GauntletHudHandler {
    /**
     * The HUD currently shown to each player, so a replaced or abandoned HUD stops
     * refreshing
     */
    private static final Map<UUID, GauntletHud> huds = new ConcurrentHashMap<>();

    /**
     * Shows the player HUD, replacing the one the player had. Every HUD is shown
     * through here
     */
    public static void showHud(Store<EntityStore> store, Ref<EntityStore> ref, PlayerRef playerRef) {
        var player = store.getComponent(ref, Player.getComponentType());
        if (player == null)
            return;

        var hud = new GauntletHud(playerRef);
        huds.put(playerRef.getUuid(), hud);
        player.getHudManager().addCustomHud(playerRef, hud);
    }

    /** Stops routing HUD events to a player who left */
    public static void forgetHud(PlayerRef playerRef) {
        huds.remove(playerRef.getUuid());
    }

    public static Map<String, HudElement> getHudElements() {
        var elements = new ArrayList<HudElement>(List.of(new SessionHud()));

        for (var plugin : GameRegistry.getPlugins(UiGamePlugin.class)) {
            elements.addAll(plugin.getHudElements());
        }
        for (var gameId : GameRegistry.getGameIds()) {
            GameRegistry.getGame(gameId).ifPresent(game -> elements.addAll(game.getHudElements()));
        }
        elements.sort(Comparator.comparingInt(HudElement::getOrder).thenComparing(HudElement::getId));

        var elementMap = new LinkedHashMap<String, HudElement>();
        for (var element : elements) {
            var previous = elementMap.putIfAbsent(element.getId(), element);
            if (previous != null) {
                GaiaLog.atWarning().log("Duplicate HUD element id: " + element.getId());
            }
        }

        return elementMap;
    }

    public static void onHudEvent(HudEvent evt) {
        var playersByWorld = new HashMap<World, List<PlayerRef>>();
        for (var player : gatherEventPlayers(evt)) {
            var world = occupiedWorld(player);
            if (world != null) {
                playersByWorld.computeIfAbsent(world, _ -> new ArrayList<>()).add(player);
            }
        }
        playersByWorld.forEach((world, players) -> GauntletUtils.runAsync(world, () -> {
            for (var player : players) {
                if (world.equals(occupiedWorld(player))) {
                    updateHud(player, evt);
                }
            }
        }));
    }

    private static void updateHud(PlayerRef player, HudEvent evt) {
        var hud = huds.get(player.getUuid());
        if (hud == null) {
            return;
        }
        if (evt.isRefresh()) {
            hud.refresh(evt.getHudId());
        } else if (evt.getHudId() != null) {
            hud.onEvent(evt.getHudData(), evt.getHudId());
        }
    }

    @Nullable
    private static World occupiedWorld(PlayerRef player) {
        var ref = player.getReference();
        return ref == null ? null : ref.getStore().getExternalData().getWorld();
    }

    private static Collection<PlayerRef> gatherEventPlayers(HudEvent evt) {
        if (evt.getPlayers() != null) {
            return evt.getPlayers();
        }
        if (evt.getSessionId() != null) {
            var players = GauntletUtils.playersFor(evt.getSessionId());
            return players;
        }

        return Universe.get().getPlayers();
    }

}
