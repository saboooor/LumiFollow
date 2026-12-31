package io.github.saboooor.lumifollow;

import net.citizensnpcs.api.ai.NavigatorParameters;
import net.citizensnpcs.api.ai.StuckAction;
import net.citizensnpcs.api.npc.MetadataStore;
import net.citizensnpcs.api.npc.NPC.Metadata;
import net.citizensnpcs.api.util.MemoryDataKey;

import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Temporary changes to a caller-owned NPC. Restore only values still owned by this run. */
final class NavigationSettings {
    private final NavigatorParameters parameters;
    private final MetadataStore data;
    private final FollowOptions options;
    private final StuckAction recovery;
    private final Setting doors, activation;
    private StuckAction previousStuckAction;
    private NavigatorParameters beforePath;
    private float speed;
    private boolean released;

    NavigationSettings(NavigatorParameters parameters, MetadataStore data, FollowOptions options, BooleanSupplier recover) {
        this.parameters = parameters;
        this.data = data;
        this.options = options;
        this.recovery = (npc, navigator) -> !released && recover.getAsBoolean();
        speed = options.walkSpeed();

        // MetadataStore has no isPersistent accessor. Save to memory only when replacing existing keys.
        MemoryDataKey saved = savedSettings();
        doors = new Setting(data, saved, Metadata.PATHFINDER_OPEN_DOORS, options.openDoors());
        activation = new Setting(data, saved, Metadata.ACTIVATION_RANGE, (int) Math.ceil(options.range()));
    }

    private MemoryDataKey savedSettings() {
        MemoryDataKey saved = new MemoryDataKey();
        if (data.has(Metadata.PATHFINDER_OPEN_DOORS) || data.has(Metadata.ACTIVATION_RANGE)) data.saveTo(saved);
        return saved;
    }

    void apply() {
        // Citizens adds DoorExaminer to each local path from the typed flag. Never edit the default list.
        doors.apply(data);
        activation.apply(data);
    }

    // Citizens clones the defaults in setTarget, but also serializes them on every autosave.
    // Keep the overrides just long enough to create a path, including retries and recovery.
    void navigate(Runnable setTarget) {
        if (beforePath != null) {
            setTarget.run();
            return;
        }
        NavigatorParameters saved = parameters.clone();
        previousStuckAction = parameters.stuckAction();
        beforePath = saved;
        try {
            parameters.range(options.range()).speedModifier(speed)
                    .distanceMargin(Math.min(2, options.stopDistance())).useNewPathfinder(true)
                    .updatePathRate(options.updatePathTicks()).stationaryTicks(options.stationaryTicks())
                    .stuckAction(recovery);
            setTarget.run();
        } finally {
            // A synchronous Citizens listener may already have released or replaced this run.
            if (beforePath == saved) restorePath();
        }
    }

    void speed(NavigatorParameters local, float value) {
        speed = value;
        if (local != null && local != parameters) local.speedModifier(value);
    }

    private void restorePath() {
        if (parameters.stuckAction() == recovery) parameters.stuckAction(previousStuckAction);
        NavigatorParameters saved = beforePath;
        if (saved == null) return;
        beforePath = null;
        if (parameters.range() == options.range()) parameters.range(saved.range());
        if (parameters.speedModifier() == speed) parameters.speedModifier(saved.speedModifier());
        if (parameters.distanceMargin() == Math.min(2, options.stopDistance())) parameters.distanceMargin(saved.distanceMargin());
        if (parameters.useNewPathfinder()) parameters.useNewPathfinder(saved.useNewPathfinder());
        if (parameters.updatePathRate() == options.updatePathTicks()) parameters.updatePathRate(saved.updatePathRate());
        if (parameters.stationaryTicks() == options.stationaryTicks()) parameters.stationaryTicks(saved.stationaryTicks());
    }

    void restore() {
        released = true;
        restorePath();
        MemoryDataKey saved = savedSettings();
        doors.restore(data, saved);
        activation.restore(data, saved);
    }

    private record Setting(Metadata key, Object original, boolean persistent, Object value) {
        Setting(MetadataStore data, MemoryDataKey saved, Metadata key, Object value) {
            this(key, data.get(key), saved.keyExists(key.getKey()), value);
        }

        void apply(MetadataStore data) {
            if (!Objects.equals(original, value)) data.set(key, value);
        }

        void restore(MetadataStore data, MemoryDataKey saved) {
            // Our overrides were transient. A newly persisted value belongs to another writer.
            if (Objects.equals(original, value) || saved.keyExists(key.getKey())
                    || !Objects.equals(data.get(key), value)) return;
            if (original == null) data.remove(key);
            else if (persistent) data.setPersistent(key, original);
            else data.set(key, original);
        }
    }
}
