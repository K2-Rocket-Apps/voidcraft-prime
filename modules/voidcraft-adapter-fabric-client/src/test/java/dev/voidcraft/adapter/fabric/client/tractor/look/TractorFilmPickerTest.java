package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorFilmPicker.Film;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorMovieCardTest.Recorder;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorMovieCardTest.Word;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The three tractor films an operator can start when there is no beam to watch. */
class TractorFilmPickerTest {

    private static Recorder drawn(int[] window, Film under, double t, boolean calm) {
        Recorder ink = new Recorder();
        TractorFilmPicker.draw(ink, window[0], window[1], List.of(Film.values()), under, t, calm);
        return ink;
    }

    @Test
    @DisplayName("each film's words are whole and in its own card, and none lies over another, in every window")
    void words() {
        for (int[] window : TractorMovieCardTest.WINDOWS) {
            Recorder ink = drawn(window, Film.PUSHOFF, 1.3, false);
            for (Film film : Film.values()) {
                double[] card = TractorFilmPicker.card(window[0], window[1], 3, film.ordinal());
                List<Word> own = ink.words.stream().filter(word -> word.x() >= card[0] && word.right() <= card[2]
                        && word.y() >= card[1] && word.bottom() <= card[3]).toList();
                assertEquals(4, own.size(), film + " in " + window[0] + "x" + window[1] + ": " + ink.words);
            }
            for (int a = 0; a < ink.words.size(); a++) {
                Word word = ink.words.get(a);
                assertFalse(word.text().contains("voidcraft."), word.text());
                assertTrue(word.x() >= 0 && word.right() <= window[0] && word.y() >= 0 && word.bottom() <= window[1],
                        word.toString());
                for (Word other : ink.words.subList(a + 1, ink.words.size())) {
                    assertFalse(word.over(other), word + " over " + other + " at " + window[0]);
                }
            }
        }
    }

    @Test
    @DisplayName("a click on a card is that film, and one beside the cards is none")
    void clicks() {
        for (int[] window : TractorMovieCardTest.WINDOWS) {
            for (Film film : Film.values()) {
                double[] card = TractorFilmPicker.card(window[0], window[1], 3, film.ordinal());
                assertEquals(film.ordinal(), TractorFilmPicker.at(window[0], window[1], 3, (card[0] + card[2]) / 2,
                        (card[1] + card[3]) / 2));
            }
            assertEquals(-1, TractorFilmPicker.at(window[0], window[1], 3, 2, 2));
        }
    }

    @Test
    @DisplayName("each film is started for this player to watch")
    void commands() {
        assertEquals(List.of("voidcraftdev scenario tractor towline watch",
                "voidcraftdev scenario tractor pushoff watch", "voidcraftdev scenario tractor bringin watch"),
                List.of(Film.values()).stream().map(Film::command).toList());
    }

    @Test
    @DisplayName("only the films this player's server lets them start are offered, and none to anyone else")
    void offered() {
        assertEquals(List.of(), TractorFilmPicker.offered(new CommandDispatcher<Object>().getRoot()));
        assertEquals(List.of(), TractorFilmPicker.offered(server(false).getRoot()),
                "a name typed after 'scenario' says nothing of which there are");
        assertEquals(List.of(Film.TOWLINE, Film.BRINGIN), TractorFilmPicker.offered(server(true).getRoot()));
        assertEquals(Optional.of(Film.BRINGIN), TractorFilmPicker.numbered(2, List.of(Film.TOWLINE, Film.BRINGIN)));
        assertEquals(Optional.empty(), TractorFilmPicker.numbered(3, List.of(Film.TOWLINE, Film.BRINGIN)));
        assertEquals(Optional.empty(), TractorFilmPicker.numbered(0, List.of(Film.TOWLINE)));
    }

    @Test
    @DisplayName("the server's own command tree offers an operator all three films and any other player none")
    void theRealTreeOffersAllThreeToAnOperatorOnly() {
        // The tree is built with no gateway installed: who is offered a word is the tree's own rule, not the server's.
        CommandDispatcher<net.minecraft.commands.CommandSourceStack> real = new CommandDispatcher<>();
        dev.voidcraft.adapter.fabric.devcommand.DevCommands.register(real);
        assertEquals(List.of(Film.values()), TractorFilmPicker.offered(sent(real.getRoot(), player(4))),
                "an operator is offered all three");
        assertEquals(List.of(), TractorFilmPicker.offered(sent(real.getRoot(), player(0))),
                "a player who may not start them is offered none");
        assertEquals(List.of(), TractorFilmPicker.offered(sent(real.getRoot(), player(2))));
    }

    /** The tree a server sends one player: only the nodes they may use, as Minecraft's own command packet copies it. */
    private static <S> com.mojang.brigadier.tree.CommandNode<Object> sent(
            com.mojang.brigadier.tree.CommandNode<S> root, S source) {
        CommandDispatcher<Object> copy = new CommandDispatcher<>();
        copyChildren(root, copy.getRoot(), source);
        return copy.getRoot();
    }

    private static <S> void copyChildren(com.mojang.brigadier.tree.CommandNode<S> from,
            com.mojang.brigadier.tree.CommandNode<Object> to, S source) {
        for (com.mojang.brigadier.tree.CommandNode<S> child : from.getChildren()) {
            if (!child.canUse(source)) {
                continue;
            }
            com.mojang.brigadier.tree.CommandNode<Object> made = child
                    instanceof com.mojang.brigadier.tree.LiteralCommandNode<S>
                    ? word(child.getName()).build()
                    : RequiredArgumentBuilder.<Object, String>argument(child.getName(), StringArgumentType.word())
                            .build();
            to.addChild(made);
            copyChildren(child, to.getChild(child.getName()), source);
        }
    }

    private static net.minecraft.commands.CommandSourceStack player(int level) {
        return new net.minecraft.commands.CommandSourceStack(net.minecraft.commands.CommandSource.NULL,
                net.minecraft.world.phys.Vec3.ZERO, net.minecraft.world.phys.Vec2.ZERO, null, level, "player",
                net.minecraft.network.chat.Component.literal("player"), null, null);
    }

    private static LiteralArgumentBuilder<Object> word(String word) {
        return LiteralArgumentBuilder.literal(word);
    }

    private static CommandDispatcher<Object> server(boolean films) {
        LiteralArgumentBuilder<Object> scenario = word("scenario")
                .then(RequiredArgumentBuilder.<Object, String>argument("name", StringArgumentType.word()));
        if (films) {
            scenario.then(word("tractor").then(word("towline").then(word("watch"))).then(word("pushoff"))
                    .then(word("bringin").then(word("watch"))));
        }
        CommandDispatcher<Object> dispatcher = new CommandDispatcher<>();
        dispatcher.register(word("voidcraftdev").then(scenario));
        return dispatcher;
    }

    @Test
    @DisplayName("the card under the mouse stands out, the little beams run as their film's does, and calm holds still")
    void lively() {
        int[] window = {1920, 1080};
        assertNotEquals(drawn(window, Film.TOWLINE, 1.0, false).shapes, drawn(window, Film.BRINGIN, 1.0, false).shapes);
        assertNotEquals(drawn(window, null, 1.0, false).shapes, drawn(window, null, 1.2, false).shapes);
        assertEquals(drawn(window, null, 1.0, true).shapes, drawn(window, null, 1.2, true).shapes);
        assertTrue(run(Film.PUSHOFF) > 0, "a push runs outward");
        assertTrue(run(Film.BRINGIN) < 0, "a ship brought in is reeled");
    }

    private static double run(Film film) {
        return TractorFilmPicker.pulse(film, 0.3) - TractorFilmPicker.pulse(film, 0.2);
    }

    @Test
    void aStartedFilmIsKnownFromItsCommand() {
        for (TractorFilmPicker.Film film : TractorFilmPicker.Film.values()) {
            assertEquals(java.util.Optional.of(film), TractorFilmPicker.started(film.command()));
        }
        assertEquals(java.util.Optional.of(TractorFilmPicker.Film.PUSHOFF),
                TractorFilmPicker.started("voidcraftdev scenario tractor pushoff"));
        assertEquals(java.util.Optional.of(TractorFilmPicker.Film.BRINGIN),
                TractorFilmPicker.started("voidcraftdev scenario bringin watch"), "the plain name starts it too");
        assertEquals(java.util.Optional.empty(), TractorFilmPicker.started("voidcraftdev scenario tow"));
        assertEquals(java.util.Optional.empty(),
                TractorFilmPicker.started("say " + TractorFilmPicker.Film.PUSHOFF.command()));
    }

    @Test
    void aFilmGivesItsTitleToItsOwnShipsOnly() {
        TractorFilmPicker.Started started = new TractorFilmPicker.Started();
        assertEquals(null, started.of(7L, 1.0, 100.0));
        started.command("voidcraftdev scenario pushoff watch", 100.0);
        assertEquals(null, started.of(7L, 30.0, 110.0), "a beam that already held when the film was started");
        assertEquals(TractorFilmPicker.Film.PUSHOFF, started.of(8L, 2.0, 112.0));
        assertEquals(TractorFilmPicker.Film.PUSHOFF, started.of(8L, 40.0, 150.0));
        assertEquals(null, started.of(9L, 1.0, 151.0), "another ship's beam");
        started.command("voidcraftdev scenario stop", 152.0);
        assertEquals(null, started.of(8L, 1.0, 153.0));
        started.command("voidcraftdev scenario tractor towline", 200.0);
        assertEquals(null, started.of(10L, 1.0, 441.0), "too long ago");
        started.command("voidcraftdev scenario tractor towline", 500.0);
        started.forget();
        assertEquals(null, started.of(10L, 1.0, 501.0), "another server");
        started.command("voidcraftdev scenario tractor towline", 600.0);
        started.command("help", 601.0);
        assertEquals(TractorFilmPicker.Film.TOWLINE, started.of(10L, 1.0, 603.0));
    }
}
