package dev.voidcraft.adapter.fabric.bugreport;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.Property;

/**
 * The log lines a bug report carries (ADR-0159 D5): {@code WARN} and {@code ERROR} from any logger, and {@code INFO}
 * from Voidcraft's own, while somebody records. Used on the server for the server trace and on the client for the
 * client log, one tap a side.
 *
 * <p><b>Never chat, never Lumen.</b> A line with {@code [CHAT]} in it, a line from a chat logger, and every line from
 * a Lumen or ship-computer logger are dropped before they are kept.
 *
 * <p><b>Bounded and off the logging thread's back.</b> {@link #append} runs on whatever thread logged; it only
 * offers to a bounded queue ({@link #MAX_QUEUED}) and counts what it could not keep, and nothing in it waits. At most
 * {@link #PER_SECOND} lines a second are kept. The game thread takes them with {@link #drain}.
 */
public final class BugRecorderLogTap extends AbstractAppender {

    /** Lines kept in a second. */
    public static final int PER_SECOND = 50;
    /** Lines waiting to be drained. */
    public static final int MAX_QUEUED = 2_000;

    private static final String ROOT = rootPackage();

    private final ConcurrentLinkedQueue<String> lines = new ConcurrentLinkedQueue<>();
    private final AtomicInteger queued = new AtomicInteger();
    private final AtomicLong windowStart = new AtomicLong();
    private final AtomicInteger inWindow = new AtomicInteger();
    private final AtomicLong dropped = new AtomicLong();
    private volatile boolean listening;

    private BugRecorderLogTap(String name) {
        super(name, null, null, true, Property.EMPTY_ARRAY);
    }

    /**
     * Attaches a tap to the root logger.
     *
     * @param name the appender's name, one a side
     * @return the tap, not listening yet
     */
    public static BugRecorderLogTap attach(String name) {
        BugRecorderLogTap tap = new BugRecorderLogTap(name);
        tap.start();
        LoggerContext context = (LoggerContext) LogManager.getContext(false);
        Configuration configuration = context.getConfiguration();
        configuration.addAppender(tap);
        configuration.getRootLogger().addAppender(tap, Level.INFO, null);
        context.updateLoggers();
        return tap;
    }

    /** Starts or stops keeping lines; stopping forgets what is queued. */
    public void listen(boolean on) {
        listening = on;
        if (!on) {
            lines.clear();
            queued.set(0);
        }
    }

    /** Lines dropped since the tap was attached. */
    public long dropped() {
        return dropped.get();
    }

    /** Takes what is queued, oldest first. */
    public List<String> drain() {
        List<String> taken = new ArrayList<>();
        String line;
        while ((line = lines.poll()) != null) {
            queued.decrementAndGet();
            taken.add(line);
        }
        return taken;
    }

    @Override
    public void append(LogEvent event) {
        if (!listening) {
            return;
        }
        String logger = event.getLoggerName() == null ? "" : event.getLoggerName();
        Level level = event.getLevel();
        boolean voidcraft = logger.startsWith(ROOT) || logger.startsWith("voidcraft");
        if (!keeps(logger, level.isMoreSpecificThan(Level.WARN), voidcraft)) {
            return;
        }
        String message = event.getMessage() == null ? "" : event.getMessage().getFormattedMessage();
        if (message.contains("[CHAT]")) {
            return;
        }
        long now = event.getTimeMillis();
        long start = windowStart.get();
        if (now - start >= 1_000L && windowStart.compareAndSet(start, now)) {
            inWindow.set(0);
        }
        if (inWindow.incrementAndGet() > PER_SECOND || queued.incrementAndGet() > MAX_QUEUED) {
            if (queued.get() > MAX_QUEUED) {
                queued.decrementAndGet();
            }
            dropped.incrementAndGet();
            return;
        }
        lines.offer(String.format(Locale.ROOT, "%tT [%s] %s: %s", now, level, logger, message));
    }

    /** The mod's root package, the first two names of this class's own, with no trailing dot. */
    public static String rootPackage() {
        String name = BugRecorderLogTap.class.getPackageName();
        int first = name.indexOf('.');
        int second = name.indexOf('.', first + 1);
        return second < 0 ? name : name.substring(0, second);
    }

    /**
     * Whether a line from this logger at this level is one a report may carry.
     *
     * @param logger the logger's name
     * @param warnOrWorse whether the line is {@code WARN} or worse
     * @param voidcraft whether the logger is Voidcraft's own
     */
    static boolean keeps(String logger, boolean warnOrWorse, boolean voidcraft) {
        String lower = logger.toLowerCase(Locale.ROOT);
        if (lower.contains("lumen") || lower.contains("computer") || lower.contains("chat")) {
            return false;
        }
        return warnOrWorse || voidcraft;
    }
}
