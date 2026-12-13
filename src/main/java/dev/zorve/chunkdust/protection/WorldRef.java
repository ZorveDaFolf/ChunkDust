package dev.zorve.chunkdust.protection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.bukkit.World;

/** A loaded world's id and name, copied so code that resolves zones doesn't need the Bukkit API. */
public record WorldRef(UUID id, String name) {

    /** Copies the id and name of each world. Safe on any thread. */
    public static List<WorldRef> of(Collection<World> worlds) {
        List<WorldRef> refs = new ArrayList<>(worlds.size());
        for (World world : worlds) {
            refs.add(new WorldRef(world.getUID(), world.getName()));
        }
        return refs;
    }
}
