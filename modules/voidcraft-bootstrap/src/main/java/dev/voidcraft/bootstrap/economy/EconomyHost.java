package dev.voidcraft.bootstrap.economy;

import dev.voidcraft.adapter.fabric.economy.EconomyCommands;
import dev.voidcraft.adapter.fabric.economy.EconomyPricePacket;
import dev.voidcraft.adapter.fabric.economy.EconomySaves;
import dev.voidcraft.adapter.fabric.economy.EconomyStamp;
import dev.voidcraft.adapter.fabric.economy.RecipeReader;
import dev.voidcraft.application.economy.EconomyDesk;
import dev.voidcraft.domain.economy.EconomyJournal;
import dev.voidcraft.domain.economy.EconomyRecord;
import dev.voidcraft.model.economy.PriceTable;
import dev.voidcraft.model.economy.RecipeBook;
import dev.voidcraft.persistence.economy.FileEconomyJournal;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Opens the Survival economy (ADR-0196) with the world: its settings from {@code config/voidcraft-economy.properties},
 * its journal at {@code <world>/voidcraft/economy/journal.log}, and its prices derived from the recipes the server has
 * loaded, again after every data-pack reload. A settings file that is refused, or a journal that cannot be read, keeps
 * the economy closed (every trade refused) rather than paying at prices nobody set.
 */
public final class EconomyHost {

    /** The settings file's name, in the config directory. */
    public static final String FILE = "voidcraft-economy.properties";

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/economy");
    private static final int EXPIRY_PERIOD_TICKS = 20;

    private static volatile EconomyHost running;

    private final MinecraftServer server;
    private final EconomyDesk desk;
    private final FileEconomyJournal journal;

    private EconomyHost(MinecraftServer server, EconomyDesk desk, FileEconomyJournal journal) {
        this.server = server;
        this.desk = desk;
        this.journal = journal;
    }

    /** Registers the attachment, the save hook's source, the commands and the lifecycle. Call once at init. */
    public static void register() {
        EconomyStamp.register();
        EconomySaves.useDesks(() -> {
            EconomyHost host = running;
            return host == null ? null : host.desk;
        });
        EconomyCommands commands = new EconomyCommands(EconomyHost::desk, () -> {
            EconomyHost host = running;
            if (host != null) {
                host.reprice();
            }
        }, () -> {
            EconomyHost host = running;
            if (host != null) {
                host.sendPricesToAll();
            }
        });
        CommandRegistrationCallback.EVENT.register((dispatcher, context, environment) ->
                commands.register(dispatcher, context));
        ServerLifecycleEvents.SERVER_STARTED.register(EconomyHost::start);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> stop());
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            EconomyHost host = running;
            if (host != null && success) {
                host.reprice();
                host.sendPricesToAll();
            }
        });
        EconomyPricePacket.listen();
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            EconomyHost host = running;
            if (host != null) {
                EconomySaves.joined(handler.player);
                host.sendPrices(handler.player);
            }
        });
    }

    /**
     * The economy's work in a server tick (P3, {@code TickWork.ECONOMY}): prices to the clients that just registered
     * the price channel, and the listings that ran out, once a second.
     *
     * @param server the server
     */
    public static void tick(MinecraftServer server) {
        EconomyPricePacket.sendWaiting(server, desk());
        EconomyHost host = running;
        if (host != null && server.getTickCount() % EXPIRY_PERIOD_TICKS == 0) {
            host.desk.expireListings();
        }
    }

    /** @return the world's desk, empty while no world is open or the economy is switched off */
    public static Optional<EconomyDesk> desk() {
        EconomyHost host = running;
        return host == null ? Optional.empty() : Optional.of(host.desk);
    }

    private static void start(MinecraftServer server) {
        Path config = FabricLoader.getInstance().getConfigDir().resolve(FILE);
        Optional<Map<String, String>> values = readSettings(config);
        if (values.isPresent() && "false".equalsIgnoreCase(values.get().getOrDefault("enabled", "true").trim())) {
            LOGGER.info("The Survival economy is switched off in {}", config);
            return;
        }
        Path file = server.getWorldPath(LevelResource.ROOT).resolve("voidcraft").resolve("economy")
                .resolve("journal.log");
        EconomyDesk.Settings settings;
        String refused = null;
        if (values.isEmpty()) {
            settings = EconomyDesk.Settings.defaults();
            refused = config + " could not be read";
        } else {
            Map<String, String> keys = new LinkedHashMap<>(values.get());
            keys.remove("enabled");
            EconomyDesk.Settings parsed;
            try {
                parsed = EconomyDesk.Settings.parse(keys);
            } catch (IllegalArgumentException bad) {
                parsed = EconomyDesk.Settings.defaults();
                refused = config + " was refused: " + bad.getMessage();
            }
            settings = parsed;
        }
        FileEconomyJournal journal = FileEconomyJournal.open(file);
        EconomyDesk desk = EconomyDesk.open(refused == null ? journal : new RefusedJournal(refused), new EconomySaves(
                server), System::currentTimeMillis, settings);
        EconomyHost host = new EconomyHost(server, desk, journal);
        host.reprice();
        running = host;
        if (desk.open()) {
            LOGGER.info("Survival economy open: mining hour {} cr, {} records, {} listings, fingerprint {}",
                    settings.miningHourCredits(), desk.records(), desk.activeListings().size(), desk.fingerprint());
        } else {
            LOGGER.error("Survival economy CLOSED, every trade is refused: {} (journal {} left as found)",
                    desk.closedReason().orElse("?"), file);
        }
        if (journal.tornBytes() > 0) {
            LOGGER.warn("The economy journal's last line was torn by a crash; {} bytes of it were dropped",
                    journal.tornBytes());
        }
    }

    private static void stop() {
        EconomyHost host = running;
        running = null;
        if (host != null) {
            try {
                host.journal.close();
            } catch (IOException failure) {
                LOGGER.warn("The economy journal did not close cleanly: {}", failure.toString());
            }
        }
    }

    private void reprice() {
        long started = System.nanoTime();
        Set<String> excluded = new HashSet<>(RecipeReader.serverExcluded());
        RecipeBook book = RecipeReader.read(server.getRecipeManager().getRecipes(), server.registryAccess());
        PriceTable table = EconomyDesk.derivePrices(book, desk.settings(), excluded);
        desk.usePrices(table);
        long priced = table.prices().values().stream().filter(units -> units > 0).count();
        LOGGER.info("Economy prices derived: {} of {} items sell, from {} recipes, in {} ms", priced,
                book.items().size(), book.recipes().size(), (System.nanoTime() - started) / 1_000_000);
    }

    private void sendPricesToAll() {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendPrices(player);
        }
    }

    private void sendPrices(ServerPlayer player) {
        EconomyPricePacket.send(player, desk);
    }

    /** @return the file's keys, all of them when it is absent, or empty when it cannot be read */
    static Optional<Map<String, String>> readSettings(Path file) {
        if (!Files.exists(file)) {
            return Optional.of(Map.of());
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            properties.load(reader);
        } catch (IOException | IllegalArgumentException failure) {
            LOGGER.error("{} could not be read: {}", file, failure.toString());
            return Optional.empty();
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (String key : properties.stringPropertyNames()) {
            values.put(key, properties.getProperty(key));
        }
        return Optional.of(values);
    }

    /** Keeps the desk closed, naming why, without touching the journal file. */
    private record RefusedJournal(String reason) implements EconomyJournal {
        @Override
        public List<EconomyRecord> load() throws IOException {
            throw new IOException(reason);
        }

        @Override
        public void append(EconomyRecord record) throws IOException {
            throw new IOException(reason);
        }

        @Override
        public void close() {
        }
    }
}
