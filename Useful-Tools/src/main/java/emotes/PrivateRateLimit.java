package emotes;

import java.util.*;
import java.util.function.LongSupplier;

/** Single-process sliding window; supported deployment is one backend instance. */
public final class PrivateRateLimit {
    static final PrivateRateLimit INSTANCE=new PrivateRateLimit(()->System.nanoTime()/1_000_000);
    private final LongSupplier clock;
    private final Map<String,ArrayDeque<Long>> attempts=new HashMap<>();
    public PrivateRateLimit(LongSupplier clock){this.clock=clock;}
    public synchronized int attempt(String owner) {
        long now=clock.getAsLong();
        attempts.entrySet().removeIf(e->{e.getValue().removeIf(t->now-t>=60000);return e.getValue().isEmpty();});
        ArrayDeque<Long> times=attempts.computeIfAbsent(owner,k->new ArrayDeque<>());
        if(times.size()>=30)return Math.max(1,(int)((60000-(now-times.peekFirst())+999)/1000));
        times.addLast(now);return 0;
    }
    synchronized int buckets(){return attempts.size();}
}
