package com.gaiagauntlet.gauntlet.core.orchestrator.handlers;

import static com.gaiagauntlet.gauntlet.plugins.announcer.utils.MessageUtils.msg;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import com.gaiagauntlet.gauntlet.core.GauntletUtils;
import com.gaiagauntlet.gauntlet.core.admin.GaiaLog;
import com.gaiagauntlet.gauntlet.core.events.events.NewSessionEvent;
import com.gaiagauntlet.gauntlet.core.events.events.SessionComponentsEvent;
import com.gaiagauntlet.gauntlet.core.events.events.SessionEvent;
import com.gaiagauntlet.gauntlet.core.events.events.SessionPluginEvent;
import com.gaiagauntlet.gauntlet.core.events.events.SessionQueueEvent;
import com.gaiagauntlet.gauntlet.core.events.events.SessionQueueEvent.SessionQueueOp;
import com.gaiagauntlet.gauntlet.core.games.interfaces.GameController;
import com.gaiagauntlet.gauntlet.core.games.registries.GameRegistry;
import com.gaiagauntlet.gauntlet.core.session.components.GameSession;
import com.gaiagauntlet.gauntlet.plugins.announcer.utils.MessageUtils;
import com.hypixel.hytale.server.core.universe.world.World;

public class SessionHandlers extends HandlerUtils {
    public static void handleNewSession(World hub, NewSessionEvent sessionEvt) {

        var gameSession = sessionEvt.getNewSession();
        // validate loaded games

        if (gameSession.getGameSequence() != null) {

            var games = new ArrayList<String>();
            for (var game : gameSession.getGameSequence()) {
                if (!GameRegistry.hasGame(game)) {
                    Resolve.error(sessionEvt, gameSession, "session.generic.missing.game");
                    continue;
                }
                games.add(game);
            }
            gameSession.setGames(games);
            installDefaults(gameSession, gameSession.getGameSequence());
        }

        var success = withResource().addSession(gameSession);
        if (success) {
            sessionEvt.complete(GaiaLog.atInfo().withSession(gameSession).log(
                    msg("server.gg.commands.session.create.success").param("sessionId", gameSession.getId())));
        } else {
            sessionEvt.complete(GaiaLog.atWarning().log("Unable to add session! It already exists"));
        }
    }

    public static void handleSession(World hub, SessionEvent sessionEvt) {
        var sessionOp = sessionFor(sessionEvt.getSessionId());

        if (!sessionOp.isPresent()) {
            sessionEvt.complete(GaiaLog.atError().withSession(sessionEvt.getSessionId())
                    .log("Session " + sessionEvt.getSessionId() + " is not present"));
            return;
        }
        var session = sessionOp.get();

        switch (sessionEvt.getOp()) {
            case SETUP -> {
                setupGame(hub, sessionEvt, session);
                return;
            }
            case CLEAN -> {
                cleanGame(hub, sessionEvt, session);
                return;
            }
            case DELETE -> {
                deleteSession(hub, sessionEvt, session);
                return;
            }
            case RECOVER -> {
                recoverSession(sessionEvt, session);
                return;
            }
        }
    }

    private static void recoverSession(SessionEvent sessionEvt, GameSession session) {
        var state = session.getSessionState();
        if (!state.active()) {
            Resolve.success(sessionEvt, session, msg("server.gg.events.session.recover.idle")
                    .param("sessionState", state.toString()));
            return;
        }
        session.abandon("Recovered from " + state);
        refreshHud(session);
        Resolve.success(sessionEvt, session, msg("server.gg.events.session.recover.success")
                .param("sessionState", state.toString()));
    }

    private static void setupGame(World hub, SessionEvent sessionEvt, GameSession session) {
        if (!session.available()) {
            sessionEvt.complete(GaiaLog.atError().withSession(session)
                    .log(MessageUtils.msg("server.gg.events.session.error.unavailable")
                            .param("sessionState", session.getSessionState().toString())
                            .param("sessionId", session.getId())
                            .param("action", "being set up")));
            return;
        }

        var nextGameId = session.getNext();

        if (!(GameRegistry.getGame(nextGameId).orElse(null) instanceof GameController game)) {
            sessionEvt.complete(GaiaLog.atError().withSession(session)
                    .log(MessageUtils.msg("server.gg.events.session.generic.missing.game")
                            .param("gameId", String.valueOf(nextGameId))));
            return;
        }

        // pass stuff to the game
        // mark the next game as running
        session.startNext();
        var attempt = session.getGeneration();
        refreshHud(session);
        var starting = msg("server.gg.gauntlet.session.starting").param("game", game.getDisplayName());
        for (var player : GauntletUtils.playersFor(session)) {
            player.sendMessage(starting);
        }
        var future = game.setupGame(hub.getEntityStore().getStore(), session);
        future.whenComplete((value, error) -> {
            // run on the hub thread
            GauntletUtils.run(hub, () -> {
                if (!session.isCurrent(attempt)) {
                    Resolve.success(sessionEvt, session, msg("server.gg.events.session.stale")
                            .param("action", "setup").param("attempt", attempt));
                    return;
                }
                if (error != null) {
                    // errored
                    GaiaLog.atError().withSession(session).withCause(error)
                            .log(MessageUtils.msg("server.gg.events.session.setup.error")
                                    .param("sessionId", session.getId())
                                    .param("gameId", nextGameId)
                                    .param("reason", MessageUtils.reason(error)));

                    session.setErrored("Error thrown during setup");
                    // cancel the game immediately - run on the hub thread
                    cleanGame(hub, sessionEvt, session);
                    return;
                }

                var check = session.setRunning(attempt);
                if (!check) {
                    // something has gone horribly wrong
                    GaiaLog.atError().withSession(session)
                            .log(MessageUtils.msg("server.gg.events.session.setup.invalid")
                                    .param("sessionId", session.getId())
                                    .param("gameId", nextGameId));

                    session.setErrored("Game was in a weird state when starting (session state mismatch)");
                    // cancel the game immediately - run on the hub thread
                    cleanGame(hub, sessionEvt, session);
                    return;
                }
                refreshHud(session);

                try {
                    var players = GauntletUtils.playersFor(session);
                    // run the player connection logic
                    joinGame(hub, session, players).whenComplete((_, e) -> {
                        if (e != null) {
                            Resolve.error(sessionEvt, session,
                                    msg("server.gg.events.session.join.error").param("players", players.size()), e);
                            return;
                        }
                    });
                } catch (Exception e) {
                    GaiaLog.atError(e).withSession(session).log(msg("server.gg.events.players.join.warn")
                            .param("playerName", "all session players")
                            .param("reason", MessageUtils.reason(e)));
                }
                sessionEvt.complete(GaiaLog.atInfo().withSession(session)
                        .log(MessageUtils.msg("server.gg.events.session.setup.success")
                                .param("sessionId", session.getId())
                                .param("gameId", nextGameId)));
            });
        });
    }

    private static void cleanGame(World hub, SessionEvent sessionEvt, GameSession session) {
        var currentGame = session.getCurrentGame();
        var isCleaning = session.setCleaning(currentGame);

        if (!isCleaning) {
            sessionEvt.complete(GaiaLog.atError().withSession(session)
                    .log(MessageUtils.msg("server.gg.events.session.error.unavailable")
                            .param("sessionState", session.getSessionState().toString())
                            .param("sessionId", session.getId())
                            .param("action", "cleaning. Already getting cleaned up!")));
            return;
        }
        refreshHud(session);

        if (!(GameRegistry.getGame(currentGame).orElse(null) instanceof GameController game)) {
            session.setErrored("No current game is available to cancel");
            refreshHud(session);
            sessionEvt.complete(GaiaLog.atError().withSession(session)
                    .log(MessageUtils.msg("server.gg.events.session.error.nocurrent")
                            .param("sessionId", session.getId())));
            return;
        }

        // pass stuff to the game
        var attempt = session.getGeneration();
        var future = game.cleanGame(hub, session);
        future.whenComplete((value, error) -> {
            // run on the hub thread
            GauntletUtils.run(hub, () -> {
                if (!session.isCurrent(attempt)) {
                    Resolve.success(sessionEvt, session, msg("server.gg.events.session.stale")
                            .param("action", "clean").param("attempt", attempt));
                    return;
                }
                if (error != null) {
                    GaiaLog.atError().withSession(session).withCause(error)
                            .log(MessageUtils.msg("server.gg.events.session.setup.error")
                                    .param("sessionId", session.getId())
                                    .param("gameId", currentGame)
                                    .param("reason", MessageUtils.reason(error)));
                    session.setErrored("Error thrown when cancelling");
                } else {
                    var success = session.setComplete(currentGame);
                    if (!success) {
                        sessionEvt.complete(GaiaLog.atError().withSession(session)
                                .log(MessageUtils.msg("server.gg.events.session.error.unavailable")
                                        .param("sessionState", session.getSessionState().toString())
                                        .param("sessionId", session.getId())
                                        .param("action", "completing")));
                        return;
                    }
                }

                refreshHud(session);
                Resolve.success(sessionEvt, session, "server.gg.events.session.clean.success");
            });
        });
    }

    private static void deleteSession(World hub, SessionEvent sessionEvt, GameSession session) {
        // if the game is running, cancel it
        if (!session.available()) {
            cleanGame(hub, sessionEvt, session);
            return;
        }

        // clean players
        // for (var player : session.getParticipants())

        var players = GauntletUtils.playersFor(session);
        var resource = withResource();
        resource.removeSession(session);
        refreshHud(players);
        Resolve.success(sessionEvt, session, "server.gg.events.session.destroy.success");
    }

    public static void handleSessionQueue(World hub, SessionQueueEvent sessionEvt) {
        if (!(sessionFor(sessionEvt.getSessionId()).orElse(null) instanceof GameSession session)) {
            Resolve.error(sessionEvt, MessageUtils.msg("server.gg.events.session.missing").param("sessionId",
                    sessionEvt.getSessionId()));

            return;
        }

        var op = sessionEvt.getOp();
        var gameQueue = sessionEvt.getNewQueue();
        // validate games
        if (op != SessionQueueOp.REMOVE) {
            for (var game : gameQueue) {
                if (!GameRegistry.hasGame(game)) {
                    // validation failed
                    var e = new IllegalStateException("Invalid State");
                    sessionEvt.complete(
                        GaiaLog.atError(e).withSession(session)
                            .log(MessageUtils.msg("server.gg.events.session.generic.missing.game")
                                .param("sessionId", session.getId())
                                .param("cause", MessageUtils.reason(e))
                                .param("gameId", game)));
                    return;
                }
            }
        }

        if (gameQueue.size() == 0) {
            Resolve.error(sessionEvt, session, "server.gg.events.game.queue.missing");
            return;
        }

        switch (op) {
            case SET -> {
                session.setGames(gameQueue);
                installDefaults(session, gameQueue);
                refreshHud(session);
                Resolve.success(sessionEvt, session, MessageUtils.msg("server.gg.events.session.game.success")
                        .param("action", "set the games list"));
                return;
            }
            case REMOVE -> {
                var removed = 0;
                for (var game : gameQueue) {
                    var success = session.removeGame(game);
                    if (success)
                        removed++;
                }
                refreshHud(session);
                Resolve.success(sessionEvt, session, MessageUtils.msg("server.gg.events.session.game.removal.success")
                        .param("games", removed));
                return;
            }
            case APPEND -> {
                session.addGames(gameQueue);
                installDefaults(session, gameQueue);
                refreshHud(session);
                Resolve.success(sessionEvt, session, MessageUtils.msg("server.gg.events.session.game.success")
                        .param("action", "appended " + gameQueue.size() + " game(s)"));
            }
        }
    }

    public static void handleSessionComponents(World hub, SessionComponentsEvent componentsEvt) {
        if (!(sessionFor(componentsEvt.getSessionId()).orElse(null) instanceof GameSession session)) {
            Resolve.error(componentsEvt, MessageUtils.msg("server.gg.events.session.missing").param("sessionId",
                    componentsEvt.getSessionId()));
            return;
        }
        if (!session.available() || !session.putAll(componentsEvt.getComponents())) {
            Resolve.error(componentsEvt, session, MessageUtils.msg("server.gg.events.session.error.unavailable")
                    .param("sessionState", session.getSessionState().toString())
                    .param("action", "changing its components"));
            return;
        }
        refreshHud(session);
        Resolve.success(componentsEvt, session, MessageUtils.msg("server.gg.events.session.components.success")
                .param("components", String.join(", ", componentsEvt.getComponents().keySet())));
    }

    public static void handleSessionPlugin(World hub, SessionPluginEvent pluginEvt) {
        if (!(sessionFor(pluginEvt.getSessionId()).orElse(null) instanceof GameSession session)) {
            Resolve.error(pluginEvt, MessageUtils.msg("server.gg.events.session.missing").param("sessionId",
                    pluginEvt.getSessionId()));
            return;
        }

        var pluginId = pluginEvt.getPluginId();
        if (!GameRegistry.hasPlugin(pluginId)) {
            Resolve.error(pluginEvt, session,
                    MessageUtils.msg("server.gg.events.session.plugin.missing").param("pluginId", pluginId));
            return;
        }

        if (!session.available()) {
            Resolve.error(pluginEvt, session, MessageUtils.msg("server.gg.events.session.error.unavailable")
                    .param("sessionState", session.getSessionState().toString())
                    .param("action", "changing plugins"));
            return;
        }

        var installed = session.getPlugins();
        switch (pluginEvt.getOp()) {
            case INSTALL -> {
                var plugins = GameRegistry.withDependencies(List.of(pluginId));
                for (var id : plugins) {
                    if (!GameRegistry.hasPlugin(id)) {
                        Resolve.error(pluginEvt, session,
                                MessageUtils.msg("server.gg.events.session.plugin.missing").param("pluginId", id));
                        return;
                    }
                }
                var added = plugins.stream().filter(installed::add).toList();
                Resolve.success(pluginEvt, session, MessageUtils.msg("server.gg.events.session.plugin.install.success")
                        .param("plugins", added.isEmpty() ? "nothing new" : String.join(", ", added)));
            }
            case UNINSTALL -> {
                if (!installed.contains(pluginId)) {
                    Resolve.error(pluginEvt, session,
                            MessageUtils.msg("server.gg.events.session.plugin.absent").param("pluginId", pluginId));
                    return;
                }
                var dependents = installed.stream()
                        .filter(id -> !id.equals(pluginId))
                        .filter(id -> GameRegistry.withDependencies(List.of(id)).contains(pluginId))
                        .toList();
                if (!dependents.isEmpty()) {
                    Resolve.error(pluginEvt, session, MessageUtils.msg("server.gg.events.session.plugin.needed")
                            .param("pluginId", pluginId)
                            .param("plugins", String.join(", ", dependents)));
                    return;
                }
                installed.remove(pluginId);
                Resolve.success(pluginEvt, session, MessageUtils.msg("server.gg.events.session.plugin.uninstall.success")
                        .param("pluginId", pluginId));
            }
        }
    }

    /** Installs the default plugins of the games, and what they depend on, that the session is missing */
    private static void installDefaults(GameSession session, Collection<String> games) {
        for (var gameId : games) {
            GameRegistry.getGame(gameId).ifPresent(game -> GameRegistry.withDependencies(game.getDefaultPlugins())
                    .stream()
                    .filter(GameRegistry::hasPlugin)
                    .forEach(session.getPlugins()::add));
        }
    }
}
