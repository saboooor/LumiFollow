package io.github.saboooor.lumifollow;

import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import java.util.function.LongSupplier;

/** One approach request. Reaching the player is latched; the caller owns dialogue and rewards. */
public final class Solicitation {
    public enum State { APPROACHING, READY, TIMED_OUT }
    private final double radiusSquared;
    private final long timeoutNanos;
    private final LongSupplier clock;
    private final long started;
    private State state = State.APPROACHING;

    public Solicitation(double radius, int timeoutSeconds) {
        this(radius, timeoutSeconds, System::nanoTime);
    }
    public Solicitation(double radius, int timeoutSeconds, LongSupplier clock) {
        if (!Double.isFinite(radius) || radius <= 0 || timeoutSeconds < 1)
            throw new IllegalArgumentException("Solicitation needs a positive radius and timeout");
        this.radiusSquared = radius * radius;
        this.timeoutNanos = timeoutSeconds * 1_000_000_000L;
        this.clock = java.util.Objects.requireNonNull(clock);
        started = clock.getAsLong();
    }
    public State state() { return state; }
    public State update(LivingEntity npc, Player player) {
        if (state != State.APPROACHING) return state;
        if (clock.getAsLong() - started >= timeoutNanos) state = State.TIMED_OUT;
        else if (npc.isValid() && player.isOnline() && !player.isDead()
                && npc.getWorld().equals(player.getWorld())
                && npc.getLocation().distanceSquared(player.getLocation()) <= radiusSquared
                && npc.hasLineOfSight(player)) state = State.READY;
        return state;
    }
}
