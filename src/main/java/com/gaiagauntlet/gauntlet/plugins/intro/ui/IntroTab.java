package com.gaiagauntlet.gauntlet.plugins.intro.ui;

import java.util.ArrayList;
import java.util.Map;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import com.gaiagauntlet.gauntlet.core.GauntletUtils;
import com.gaiagauntlet.gauntlet.core.session.components.GameSession;
import com.gaiagauntlet.gauntlet.core.ui.events.AdminPageEvent;
import com.gaiagauntlet.gauntlet.core.ui.interfaces.AdminTab;
import com.gaiagauntlet.gauntlet.core.ui.pages.AdminPage;
import com.gaiagauntlet.gauntlet.core.ui.pages.Widgets;
import com.gaiagauntlet.gauntlet.plugins.auto.utils.AutoUtils;
import com.gaiagauntlet.gauntlet.plugins.intro.IntroPlugin;
import com.gaiagauntlet.gauntlet.plugins.intro.components.IntroComponent;
import com.gaiagauntlet.gauntlet.plugins.intro.utils.IntroUtils;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;

import net.lordimass.assets.sequences.CameraSequenceAsset;

public final class IntroTab implements AdminTab {

    @Nonnull @Override public String getId() {
        return "Intro";
    }

    @Nonnull @Override public String getPanel() {
        return "Gauntlet/Plugins/" + IntroPlugin.ID + "/IntroPanel.ui";
    }

    @Override public int getOrder() {
        return 75;
    }

    @Override
    public void bind(@Nonnull UIEventBuilder evt) {
        Widgets.bindValues(evt, "#IntroBegin", "intro.begin", "", Map.of("@Pick", "#IntroSequencePicker.Value"));
        Widgets.bind(evt, "#IntroCancel", "intro.cancel");
    }

    @Override
    public void buildOnce(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt, @Nullable GameSession session) {
        var ids = new ArrayList<>(CameraSequenceAsset.getAssetMap().getAssetMap().keySet());
        ids.sort(String.CASE_INSENSITIVE_ORDER);
        var saved = session == null ? null : session.get(IntroComponent.getComponentType())
                .map(IntroComponent::getSequenceAssetId).orElse(null);
        Widgets.fillPicker(cmd, "#IntroSequencePicker", Widgets.options(ids), saved);
    }

    @Override
    public void render(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt, @Nullable GameSession session) {
        var installed = session != null && IntroUtils.runs(session);
        var intro = installed ? session.get(IntroComponent.getComponentType()).orElse(null) : null;
        Widgets.field(cmd, "IntroInstalledField", session == null ? "N/A"
                : !installed ? "no, install Intro from the Session tab"
                : AutoUtils.isAuto(session) ? "yes, but Auto runs this session so Intro is off" : "yes");
        Widgets.field(cmd, "IntroStateField", session == null ? "N/A" : session.getSessionState().name());
        Widgets.field(cmd, "IntroNextField", session == null || session.getNext() == null ? "none" : session.getNext());
        Widgets.field(cmd, "IntroSequenceField", intro == null || intro.getSequenceAssetId() == null ? "none"
                : intro.getSequence() == null ? intro.getSequenceAssetId() + " (not loaded)"
                : intro.getSequenceAssetId());
        Widgets.field(cmd, "IntroTransitionField", installed && IntroUtils.transitioning(session) ? "playing" : "no");
    }

    @Nullable
    @Override
    public Message handle(
        @Nonnull String action,
        @Nonnull AdminPageEvent event,
        @Nullable GameSession session,
        @Nonnull AdminPage page
    ) {
        if (!"intro.begin".equals(action) && !"intro.cancel".equals(action)) return null;
        if (session == null) return Widgets.fail("Pick a session first");
        if (!IntroUtils.runs(session)) return Widgets.fail("Intro is not installed, so install it from the Session tab");
        if ("intro.cancel".equals(action)) {
            if (!IntroUtils.transitioning(session)) return Widgets.fail("No transition is playing");
            GauntletUtils.withHubWorld().execute(() -> {
                if (!IntroUtils.cancel(session)) page.pushStatus(Widgets.fail("The transition ended before it could be cancelled"));
            });
            return Widgets.ok("Transition cancelled for " + session.getId());
        }
        if (AutoUtils.isAuto(session)) return Widgets.fail("Auto runs this session, so Intro is off");
        if (!session.available()) return Widgets.fail("A transition can only begin between games");
        if (session.getNext() == null) return Widgets.fail("No game is queued, so queue one first");
        var sequenceId = event.pick();
        var sequence = sequenceId == null ? null : CameraSequenceAsset.getAssetMap().getAsset(sequenceId);
        if (sequence == null) return Widgets.fail("Pick a loaded camera sequence first");
        if (!IntroUtils.playable(sequence)) return Widgets.fail(sequenceId + " has no keyframes");
        GauntletUtils.withHubWorld().execute(() -> {
            if (!IntroUtils.begin(session, sequenceId)) page.pushStatus(Widgets.fail(session.getId() + " changed before the transition could begin"));
        });
        return Widgets.ok("Playing " + sequenceId + " before " + session.getNext());
    }
}
