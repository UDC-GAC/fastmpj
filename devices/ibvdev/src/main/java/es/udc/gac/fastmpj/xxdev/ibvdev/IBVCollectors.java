package es.udc.gac.fastmpj.xxdev.ibvdev;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * What ibvdev has to know about the garbage collector. IBVX keeps the arrays of the large messages registered with the network in case they are used again, and
 * the native library forgets them at the start of each collection, because their memory may be given back to the system. That is enough with the collectors that
 * free memory only while the program is stopped, after that notice. ZGC and Shenandoah move the objects and free their memory while the program runs, so with them, or with a collector that is not
 * known, nothing is kept.
 */
final class IBVCollectors
{
    /** The names that the virtual machine gives to the parts of G1 (the last one since Java 20), of the parallel collector and of the serial one. */
    private static final Set<String> KNOWN = Set.of("G1 Young Generation", "G1 Old Generation", "G1 Concurrent GC", "PS Scavenge", "PS MarkSweep", "Copy", "MarkSweepCompact");

    private IBVCollectors()
    {}

    static boolean memoryIsFreedOnlyInCollections()
    {
        List<String> names = new ArrayList<>();

        for(GarbageCollectorMXBean collector : ManagementFactory.getGarbageCollectorMXBeans())
            names.add(collector.getName());

        return memoryIsFreedOnlyInCollections(names);
    }

    static boolean memoryIsFreedOnlyInCollections(Collection<String> names)
    {
        return !names.isEmpty() && KNOWN.containsAll(names);
    }
}
