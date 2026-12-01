package com.gaiagauntlet.gauntlet.plugins.intro;

import java.util.List;

import com.gaiagauntlet.gauntlet.core.games.interfaces.UiGamePlugin;
import com.gaiagauntlet.gauntlet.core.session.registry.SessionRegistry;
import com.gaiagauntlet.gauntlet.core.ui.interfaces.AdminTab;
import com.gaiagauntlet.gauntlet.plugins.intro.components.IntroComponent;
import com.gaiagauntlet.gauntlet.plugins.intro.ui.IntroTab;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;

public class IntroPlugin implements UiGamePlugin {
    public static final String ID = "IntroPlugin";

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public String getDisplayName() {
        return "Intro";
    }

    @Override
    public List<String> getDependencies() {
        return List.of();
    }

    @Override
    public void init(JavaPlugin host) {
        IntroComponent.setComponentType(
                SessionRegistry.register(IntroComponent.ID, IntroComponent.class, IntroComponent.CODEC));
    }

    @Override
    public List<AdminTab> getAdminTabs() {
        return List.of(new IntroTab());
    }
}
