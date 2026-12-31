package io.github.saboooor.lumifollow.quests;

import net.citizensnpcs.api.npc.NPC;
import java.util.logging.Level;

/** A failure in one player's objective must not tear down every escort on that stage. */
abstract class QuestSession {
    NPC npc;
    private boolean reportedFailure;

    final void update(LumiFollowPlugin plugin, String objective, Runnable action) {
        try {
            action.run();
            reportedFailure = false;
        } catch (RuntimeException failure) {
            // Pause only the movement we own. Keep the lease, clone, origin and quest
            // progress intact so the ordinary quest update can retry this session.
            if (npc != null && plugin.leases.owner(npc) == this) {
                try {
                    plugin.following.stop(npc);
                } catch (RuntimeException stopFailure) {
                    if (stopFailure != failure) failure.addSuppressed(stopFailure);
                }
            }
            if (!reportedFailure) {
                reportedFailure = true;
                plugin.getLogger().log(Level.SEVERE, "Could not update the quest NPC for '" + objective + "'.", failure);
            }
        }
    }
}
