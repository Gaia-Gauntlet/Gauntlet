package com.gaiagauntlet.gauntlet.plugins.intro.utils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import com.gaiagauntlet.gauntlet.core.GauntletUtils;
import com.gaiagauntlet.gauntlet.core.admin.GaiaLog;
import com.gaiagauntlet.gauntlet.core.events.GauntletEventRegistry;
import com.gaiagauntlet.gauntlet.core.events.events.SessionEvent;
import com.gaiagauntlet.gauntlet.core.events.events.SessionEvent.SessionOperation;
import com.gaiagauntlet.gauntlet.core.session.components.GameSession;
import com.gaiagauntlet.gauntlet.core.session.constants.SessionState;
import com.gaiagauntlet.gauntlet.plugins.auto.utils.AutoUtils;
import com.gaiagauntlet.gauntlet.plugins.intro.IntroPlugin;
import com.gaiagauntlet.gauntlet.plugins.intro.components.IntroComponent;
import com.gaiagauntlet.gauntlet.utils.PlayerUtils;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.CameraSequenceFlags;
import com.hypixel.hytale.protocol.EasingType;
import com.hypixel.hytale.server.core.modules.camera.CameraSequenceBuilder;
import com.hypixel.hytale.server.core.modules.entity.component.HeadRotation;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;

import org.joml.Vector3d;

import net.lordimass.assets.sequences.CameraSequenceAsset;
import net.lordimass.assets.sequences.SequenceAsset;
import net.lordimass.utils.UiUtils;

public final class IntroUtils {
    private static final float CUT_SECONDS = 0.25f;

    private IntroUtils() {
    }

    public static boolean runs(@Nonnull GameSession session) {
        return session.getPlugins().contains(IntroPlugin.ID);
    }

    @Nullable
    public static IntroComponent intro(@Nonnull GameSession session) {
        if (!runs(session))
            return null;
        // later, i would like to make ensure take a runnable so that way you dont have to assemble-and-discard the component every time. This is a work around for now
        return session.get(IntroComponent.getComponentType()).orElseGet(() -> {
            var intro = new IntroComponent();
            if (session.getSessionState() != SessionState.RUNNING)
                session.put(IntroComponent.getComponentType(), intro);
            return intro;
        });
    }

    public static boolean playable(@Nullable SequenceAsset sequence) {
        return sequence != null && sequence.getKeyframes() != null && sequence.getKeyframes().length > 0;
    }

    public static boolean begin(@Nonnull GameSession session, @Nonnull String sequenceId) {
        var intro = intro(session);
        var sequence = CameraSequenceAsset.getAssetMap().getAsset(sequenceId);
        if (intro == null || AutoUtils.isAuto(session) || !session.available() || session.getNext() == null
                || !playable(sequence))
            return false;

        var sessionId = session.getId();
        var token = intro.getTransition() + 1;
        intro.setSequenceAssetId(sequenceId);
        intro.setTransition(token);
        intro.setQueuedGame(session.getNext());
        GaiaLog.atInfo().withSession(session).log("Intro plays " + sequenceId + " before " + session.getNext());

        var players = GauntletUtils.playersFor(session);
        if (players.isEmpty()) {
            finish(sessionId, token);
            return true;
        }
        for (var player : players) {
            var world = PlayerUtils.worldOf(player);
            if (world == null)
                continue;
            world.execute(() -> sequence.play(world, player,
                    () -> GauntletUtils.run(GauntletUtils.withHubWorld(), () -> finish(sessionId, token))));
        }
        return true;
    }

    private static void finish(@Nonnull String sessionId, int token) {
        var session = GauntletUtils.sessionFor(sessionId).orElse(null);
        if (session == null)
            return;
        var intro = session.get(IntroComponent.getComponentType()).orElse(null);
        if (intro == null || intro.getTransition() != token || intro.getQueuedGame() == null)
            return;
        var queued = intro.getQueuedGame();
        intro.setQueuedGame(null);
        if (!runs(session) || !session.available() || !queued.equals(session.getNext())) {
            GaiaLog.atWarning().withSession(session)
                    .log("Intro finished but " + sessionId + " no longer waits to start " + queued);
            return;
        }
        GaiaLog.atInfo().withSession(session).log("Intro starts " + queued + " in " + sessionId);
        GauntletEventRegistry.dispatch(new SessionEvent(SessionOperation.SETUP, sessionId));
    }

    public static boolean cancel(@Nonnull GameSession session) {
        var intro = session.get(IntroComponent.getComponentType()).orElse(null);
        if (intro == null || intro.getQueuedGame() == null)
            return false;
        intro.setTransition(intro.getTransition() + 1);
        intro.setQueuedGame(null);
        GaiaLog.atInfo().withSession(session).log("Intro transition cancelled in " + session.getId());
        for (var player : GauntletUtils.playersFor(session)) {
            var world = PlayerUtils.worldOf(player);
            if (world == null)
                continue;
            world.execute(() -> cut(player));
        }
        return true;
    }

    private static void cut(@Nonnull PlayerRef player) {
        var ref = player.getReference();
        if (ref == null || !ref.isValid())
            return;
        var store = ref.getStore();
        var transform = store.getComponent(ref, TransformComponent.getComponentType());
        var head = store.getComponent(ref, HeadRotation.getComponentType());
        if (transform != null && head != null) {
            var position = transform.getPosition();
            var eye = new Vector3d(position.x(), position.y() + ModelComponent.getEyeHeight(ref, store), position.z());
            new CameraSequenceBuilder()
                    .keyframe(eye, new Rotation3f(head.getRotation()), CUT_SECONDS, EasingType.SineOut)
                    .addFlag(CameraSequenceFlags.ReturnToGameplayCameraOnEnd)
                    .sendTo(player);
        }
        UiUtils.showUI(player);
    }

    public static boolean transitioning(@Nonnull GameSession session) {
        return session.get(IntroComponent.getComponentType())
                .map(intro -> intro.getQueuedGame() != null)
                .orElse(false);
    }
}
