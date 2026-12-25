package com.gaiagauntlet.gauntlet.plugins.auto.ui;

import java.util.List;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import com.gaiagauntlet.gauntlet.core.GauntletUtils;
import com.gaiagauntlet.gauntlet.core.session.components.GameSession;
import com.gaiagauntlet.gauntlet.core.ui.events.AdminPageEvent;
import com.gaiagauntlet.gauntlet.core.ui.pages.GauntletPage;
import com.gaiagauntlet.gauntlet.core.ui.pages.Widgets;
import com.gaiagauntlet.gauntlet.plugins.auto.AutoPlugin;
import com.gaiagauntlet.gauntlet.plugins.auto.components.VoteComponent;
import com.gaiagauntlet.gauntlet.plugins.auto.components.assets.SessionPreset;
import com.gaiagauntlet.gauntlet.plugins.auto.utils.AutoUtils;
import com.gaiagauntlet.gauntlet.plugins.auto.utils.VoteUtils;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;

/**
 * The next-game vote for the viewer's session: the time left, each game's share of the votes, and a
 * button per game. Once the vote closes it shows the winner and the buttons stop working.
 */
public final class VotePage extends GauntletPage {

    public static final String PAGE_ID = "Vote";
    private static final String PAGE = "Gauntlet/Plugins/" + AutoPlugin.ID + "/VotePage.ui";
    private static final String OPTION = "Gauntlet/Plugins/" + AutoPlugin.ID + "/VoteOption.ui";

    @Nullable private final GameSession opened;

    /** The vote the rows were built for, or null when they need building. */
    @Nullable private VoteComponent built;
    /** Whether the header was last laid out for a closed vote, or null before it was laid out. */
    @Nullable private Boolean builtClosed;
    private long shownDeadline = -1;

    public VotePage(@Nonnull PlayerRef playerRef, @Nullable GameSession session) {
        super(playerRef, 2000);
        this.opened = session;
    }

    @Override
    protected void build(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt) {
        cmd.append(PAGE);
        Widgets.bind(evt, "#CloseButton", "page.close");
        built = null;
        shownDeadline = -1;
    }

    @Override
    protected void render(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt) {
        var session = session();
        var vote = VoteUtils.withComponent(session);
        var closed = vote == null || vote.isClosed();
        if (vote != built || !Boolean.valueOf(closed).equals(builtClosed)) {
            built = vote;
            builtClosed = closed;
            buildRows(cmd, evt, vote);
            cmd.set("#Result.TextSpans", vote == null ? Message.raw("No vote right now")
                    : !closed ? Message.raw("")
                    : vote.getWinner() == null ? Message.raw("Vote closed")
                    : Message.raw("Up next: ").insert(VoteUtils.getPresetTitle(vote.getWinner())));
        }
        timer(cmd, closed ? -1 : AutoUtils.secondsToStart(session));
        if (vote == null) {
            cmd.set("#Summary.Text", "");
            return;
        }

        var players = Math.max(GauntletUtils.playersFor(session).size(), vote.totalVotes());
        cmd.set("#Summary.Text", vote.totalVotes() + " of " + players + " players voted");

        var tally = vote.tally();
        var mine = vote.voteOf(playerRef.getUuid());
        var options = vote.getOptions();
        for (int i = 0; i < options.size(); i++) {
            var option = options.get(i);
            var row = "#Options[" + i + "]";
            int count = tally.get(option);
            cmd.set(row + " #Bar.Value", vote.totalVotes() == 0 ? 0f : (float) count / vote.totalVotes());
            cmd.set(row + " #Count.Text", count + (count == 1 ? " vote" : " votes"));
            var picked = option.equals(mine);
            cmd.set(row + " #Pick.Text", picked ? "Voted" : "Vote");
            cmd.set(row + " #Pick.Disabled", vote.isClosed() || picked);
        }
    }

    private void buildRows(@Nonnull UICommandBuilder cmd, @Nonnull UIEventBuilder evt, @Nullable VoteComponent vote) {
        cmd.clear("#Options");
        var options = vote == null ? List.<String>of() : vote.getOptions();
        for (int i = 0; i < options.size(); i++) {
            var row = "#Options[" + i + "]";
            cmd.append("#Options", OPTION);
            cmd.set(row + " #Name.TextSpans", VoteUtils.getPresetTitle(options.get(i)));
            var preset = SessionPreset.getAssetMap().get(options.get(i));
            if (preset != null && preset.getDescription() != null) {
                cmd.set(row + " #Description.TextSpans", Message.translation(preset.getDescription()));
            }
            Widgets.bindArg(evt, row + " #Pick", "vote.cast", options.get(i));
        }
    }

    @Nullable
    @Override
    protected Message handle(@Nonnull AdminPageEvent event) {
        if (!event.action().equals("vote.cast")) return null;
        var vote = VoteUtils.withComponent(session());
        if (vote == null || vote.isClosed()) return Widgets.fail("The vote has closed");
        if (!vote.cast(playerRef.getUuid(), event.arg())) return Widgets.fail("That game is not on the vote");
        return Widgets.ok("You voted for ").insert(VoteUtils.getPresetTitle(event.arg()));
    }

    private void timer(@Nonnull UICommandBuilder cmd, int seconds) {
        var deadline = seconds < 0 ? -1 : System.currentTimeMillis() + seconds * 1000L;
        if ((deadline < 0) == (shownDeadline < 0) && (deadline < 0 || Math.abs(deadline - shownDeadline) < 1500)) return;
        shownDeadline = deadline;
        cmd.set("#TimerText.Visible", seconds >= 0);
        cmd.set("#TimerClock.Visible", seconds >= 0);
        if (seconds >= 0) {
            cmd.set("#TimerClock.Seconds", seconds);
        }
    }

    /** The viewer's session now, or the one the page opened for if they have since left it. */
    @Nullable
    private GameSession session() {
        var current = GauntletUtils.sessionFor(playerRef).orElse(null);
        return current != null ? current : opened;
    }
}
