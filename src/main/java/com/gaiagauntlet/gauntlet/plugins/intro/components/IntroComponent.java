package com.gaiagauntlet.gauntlet.plugins.intro.components;

import javax.annotation.Nullable;

import org.jetbrains.annotations.NotNull;

import com.gaiagauntlet.gauntlet.core.session.components.SessionComponent;
import com.gaiagauntlet.gauntlet.core.session.components.SessionComponentType;
import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;

import lombok.Getter;
import lombok.Setter;
import net.lordimass.assets.sequences.CameraSequenceAsset;
import net.lordimass.assets.sequences.SequenceAsset;

public final class IntroComponent implements SessionComponent {
    public static final String ID = "IntroComponent";

    public static final BuilderCodec<@NotNull IntroComponent> CODEC = BuilderCodec
            .builder(IntroComponent.class, IntroComponent::new)
            .append(new KeyedCodec<>("SequenceId", Codec.STRING),
                    (intro, v) -> intro.sequenceAssetId = v,
                    intro -> intro.sequenceAssetId)
            .add()
            .build();

    @Getter @Setter private static SessionComponentType<@NotNull IntroComponent> componentType;

    @Getter @Setter @Nullable private volatile String sequenceAssetId;
    @Getter @Setter private volatile int transition;
    @Getter @Setter @Nullable private volatile String queuedGame;

    @Nullable
    public SequenceAsset getSequence() {
        if (sequenceAssetId == null) return null;
        return CameraSequenceAsset.getAssetMap().getAsset(sequenceAssetId);
    }
}
