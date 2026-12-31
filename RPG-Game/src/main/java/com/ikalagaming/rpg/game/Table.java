package com.ikalagaming.rpg.game;

import com.ikalagaming.graphics.GraphicsContext;
import com.ikalagaming.graphics.GraphicsManager;
import com.ikalagaming.launcher.events.Shutdown;
import com.ikalagaming.rpg.client.TextPlayer;
import com.ikalagaming.rpg.client.view.GameView;
import com.ikalagaming.rpg.client.view.Outside;
import com.ikalagaming.rpg.language.PackLanguage;
import com.ikalagaming.rpg.message.ToClient;
import com.ikalagaming.rpg.message.ToServer;
import com.ikalagaming.rpg.pack.PackLibrary;
import com.ikalagaming.rpg.pack.Problems;
import com.ikalagaming.rpg.pack.TrustedPacks;
import com.ikalagaming.rpg.state.SaveFolder;
import com.ikalagaming.rpg.talk.Talks;

import lombok.NonNull;

import java.util.List;
import java.util.function.Consumer;

/** Shows the menus and the game that is played, one after another. Render thread only. */
final class Table implements Lobby.Stage, AutoCloseable {

    private final GraphicsContext graphics;
    private final GameOptions options = GameOptions.ofHome();
    private final Arrangements arrangements = Arrangements.ofHome();
    private final Lobby lobby =
            new Lobby(this, PackLibrary::ofGame, SaveFolder.ofHome(), TrustedPacks.ofHome());
    private final MenuWindow menu;
    private final DebugNote note = new DebugNote();

    /** The game that is shown, or null. */
    private OpenGame game;

    /** What shows it, or null. */
    private GameView view;

    /** Whoever plays it, or null. */
    private volatile TextPlayer player;

    Table(@NonNull GraphicsContext graphics) {
        this.graphics = graphics;
        menu = new MenuWindow(graphics, lobby, options, this::apply);
        GraphicsManager.getWindowManager().addWindow(graphics, MenuWindow.WINDOW_NAME, menu);
        GraphicsManager.getWindowManager().addWindow(graphics, DebugNote.WINDOW_NAME, note);
        lobby.refresh();
    }

    /**
     * Start a new game at once.
     *
     * @param campaign The ID of the campaign.
     * @param isKept Whether it saves itself.
     */
    void start(@NonNull String campaign, boolean isKept) {
        lobby.start(campaign, isKept);
    }

    /** Draw the next frame. */
    void frame() {
        lobby.update();
        if (view != null) {
            view.setCovered(menu.isOpen());
            view.frame();
        }
    }

    /** Have the game do what the player picked. */
    private void apply() {
        if (view != null) {
            view.setReading(options.getReading());
            view.rolls().setAutomatic(options.isRollingByItself());
        }
    }

    @Override
    public Consumer<ToClient> show(@NonNull OpenGame next) {
        game = next;
        view =
                new GameView(
                        graphics,
                        next.packs().copy(),
                        PackLanguage.read(next.packs(), PackLanguage.SOURCE, new Problems())
                                .map(List::of)
                                .orElseThrow());
        player =
                view.play(
                        new Outside() {
                            @Override
                            public void send(@NonNull ToServer message) {
                                next.send(message);
                            }

                            @Override
                            public void save() {
                                lobby.later(() -> lobby.save(null));
                            }

                            @Override
                            public void load() {
                                lobby.later(lobby::loadQuick);
                            }

                            @Override
                            public void menu() {
                                lobby.later(() -> lobby.go(Lobby.Page.GAME));
                            }

                            @Override
                            public void leave() {
                                lobby.later(lobby::leave);
                            }
                        });
        view.hotbar().arrange(arrangements.of(next.id()));
        apply();
        return view::hear;
    }

    @Override
    public void clear() {
        if (view == null) {
            return;
        }
        keep();
        note.clear();
        player = null;
        view.close();
        view = null;
        game = null;
    }

    /** Remember what the player changed in the windows of the game. */
    private void keep() {
        arrangements.keep(game.id(), view.hotbar().arrangement());
    }

    @Override
    public void refresh(@NonNull Talks talks, @NonNull PackLanguage language) {
        final TextPlayer now = player;
        if (now != null) {
            now.refresh(talks, List.of(language));
        }
    }

    @Override
    public void tell(@NonNull String text) {
        if (view != null) {
            view.tell(text);
        }
    }

    @Override
    public void debug(@NonNull List<String> lines, boolean isKept) {
        note.show(lines, isKept);
    }

    @Override
    public void saved(boolean isDone) {
        final TextPlayer now = player;
        if (now != null) {
            now.saved(isDone);
        }
    }

    @Override
    public void quit() {
        new Shutdown().fire();
    }

    @Override
    public void close() {
        if (view != null) {
            keep();
        }
        lobby.close();
    }
}
